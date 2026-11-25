package emu.grasscutter.game.systems;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;
import dev.morphia.annotations.Entity;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.ItemData;
import emu.grasscutter.data.excels.reliquary.ReliquaryAffixData;
import emu.grasscutter.data.excels.reliquary.ReliquaryMainPropData;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.inventory.ItemType;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.props.FightProperty;
import emu.grasscutter.server.packet.send.PacketArtifactTransmuterStateNotify;
import emu.grasscutter.server.packet.send.PacketReliquaryOfferDefineRsp;
import emu.grasscutter.server.packet.send.PacketReliquaryOfferExtractRsp;
import emu.grasscutter.utils.FileUtils;
import emu.grasscutter.utils.objects.WeightedList;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Artifact Transmuter: Definition (craft an artifact of a chosen set, slot, main stat and two
 * substats using Sanctifying Elixirs) and Extraction (offer 5-star artifacts and artifact EXP
 * materials to fill a progress bar that yields an Elixir). Limits and costs come from the game's
 * constant table; the transmuter runs on a recurring cycle that resets the per-cycle limits.
 */
public final class ArtifactTransmuterSystem {
    private static final String PURCHASE = "CONST_VALUE_COMPOUND_SPE_RELIQUARY_PARAMS_1";
    private static final String OFFERING = "CONST_VALUE_COMPOUND_SPE_RELIQUARY_PARAMS_2";
    private static final String OFFERING_ITEMS = "CONST_VALUE_COMPOUND_SPE_RELIQUARY_PARAMS_3";
    private static final String SET_LIMIT = "CONST_VALUE_PURCHASE_RELIQUARY_PARAM";

    private static final long CYCLE_START = Instant.parse("2026-08-12T04:00:00Z").getEpochSecond();
    private static final long CYCLE_SECONDS = Duration.ofDays(42).toSeconds();

    private static final int RET_SUCC = 0;
    private static final int RET_FAIL = 1;

    private ArtifactTransmuterSystem() {}

    /** Per-player transmuter progress. */
    @Entity(useDiscriminator = false)
    public static class State {
        public double progress;
        public int extractedThisCycle;
        public int scheduleId;
        public int cycleEndTime;
        public Map<Integer, Integer> definedSets = new HashMap<>();

        /** Moves the state to the current cycle, resetting the per-cycle limits on a new one. */
        public void ensureCycle(long now) {
            long elapsed = Math.max(0, now - CYCLE_START);
            int cycle = Math.toIntExact(elapsed / CYCLE_SECONDS + 1);
            if (cycle != this.scheduleId) {
                this.scheduleId = cycle;
                this.extractedThisCycle = 0;
                this.definedSets.clear();
            }
            this.cycleEndTime = Math.toIntExact(CYCLE_START + cycle * CYCLE_SECONDS);
        }
    }

    /** Decoded definition request. */
    record DefineReq(int configId, int scheduleId, int slot, int mainProp, List<Integer> subProps) {}

    /** Decoded extraction request. */
    record ExtractReq(int scheduleId, List<Long> guids, List<ItemParamData> items) {}

    public static State state(Player player) {
        var state = player.getTransmuterState();
        if (state == null) {
            state = new State();
            player.setTransmuterState(state);
        }
        state.ensureCycle(Instant.now().getEpochSecond());
        return state;
    }

    public static void sendState(Player player) {
        player.sendPacket(new PacketArtifactTransmuterStateNotify(state(player)));
    }

    // ---------------------------------------------------------------- Definition

    public static void handleDefine(Player player, byte[] payload, int sequence) {
        int configId = 0, scheduleId = 0, retcode = RET_FAIL;
        try {
            var req = parseDefine(payload);
            configId = req.configId();
            scheduleId = req.scheduleId();
            synchronized (player.getInventory()) {
                retcode = define(player, req) ? RET_SUCC : RET_FAIL;
            }
        } catch (IOException | RuntimeException e) {
            Grasscutter.getLogger().debug("Artifact Transmuter definition rejected", e);
        }
        // The menu refreshes from the state it holds when the reply arrives, so the new state goes first.
        if (retcode == RET_SUCC) sendState(player);
        player.sendPacket(new PacketReliquaryOfferDefineRsp(sequence, retcode, configId, scheduleId));
    }

    private static boolean define(Player player, DefineReq req) {
        var c = Config.get();
        var st = state(player);
        var inv = player.getInventory();
        var row = c.purchases.get(req.configId());
        if (row == null || req.scheduleId() != st.scheduleId) return false;
        if (req.slot() < 1 || req.slot() > 5) return false;
        if (req.subProps().size() != c.value(PURCHASE, 1)) return false;
        if (inv.getItemCountById(c.value(PURCHASE, 0)) <= 0) return false;
        if (st.definedSets.getOrDefault(row.offerSetId, 0) >= c.value(SET_LIMIT, 0)) return false;

        int elixir = c.value(PURCHASE, 3);
        int cost = c.values(PURCHASE, 4).get(req.slot() - 1);
        if (cost <= 0 || inv.getItemCountById(elixir) < cost) return false;

        ItemData piece = pickPiece(row, req.slot());
        if (piece == null) return false;
        GameItem relic = createDefined(piece, req.mainProp(), req.subProps());
        if (relic == null) return false;

        if (!inv.addItem(relic, ActionReason.ReliquaryPurchase)) return false;
        inv.payItems(List.of(new ItemParamData(elixir, cost)), 1, ActionReason.ReliquaryPurchase);
        st.definedSets.merge(row.offerSetId, 1, Integer::sum);
        player.save();
        return true;
    }

    private static ItemData pickPiece(Config.Purchase row, int slot) {
        var ids = row.items(slot);
        if (ids.isEmpty() || ids.size() != row.weights.size()) return null;
        long sum = 0;
        for (int w : row.weights) sum += Math.max(0, w);
        if (sum <= 0) return null;
        long pick = ThreadLocalRandom.current().nextLong(sum);
        for (int i = 0; i < ids.size(); i++) {
            pick -= Math.max(0, row.weights.get(i));
            if (pick < 0) {
                var data = GameData.getItemDataMap().get((int) ids.get(i));
                if (data == null
                        || data.getItemType() != ItemType.ITEM_RELIQUARY
                        || data.getSetId() != row.offerSetId
                        || data.getEquipType().getValue() != slot) return null;
                return data;
            }
        }
        return null;
    }

    /** Builds a +0 artifact with the chosen main stat and the two chosen substats. */
    static GameItem createDefined(ItemData piece, int mainPropId, List<Integer> subPropIds) {
        FightProperty mainProp = FightProperty.getPropById(mainPropId);
        if (mainProp == null || mainProp == FightProperty.FIGHT_PROP_NONE) return null;
        ReliquaryMainPropData main =
                GameData.getReliquaryMainPropDataMap().values().stream()
                        .filter(m -> m.getPropDepotId() == piece.getMainPropDepotId())
                        .filter(m -> m.getWeight() > 0 && m.getFightProp() == mainProp)
                        .min(Comparator.comparingInt(ReliquaryMainPropData::getId))
                        .orElse(null);
        if (main == null) return null;

        Set<FightProperty> used = new HashSet<>();
        used.add(mainProp);
        List<Integer> append = new ArrayList<>();
        List<Integer> chosen = new ArrayList<>();
        for (int id : subPropIds) {
            FightProperty prop = FightProperty.getPropById(id);
            if (prop == null || prop == FightProperty.FIGHT_PROP_NONE || !used.add(prop)) return null;
            var affix = pickAffix(piece.getAppendPropDepotId(), a -> a.getFightProp() == prop);
            if (affix == null) return null;
            append.add(affix.getId());
            chosen.add(affix.getId());
        }
        int target = Math.max(append.size(), Math.min(4, piece.getAppendPropNum()));
        while (append.size() < target) {
            var affix = pickAffix(piece.getAppendPropDepotId(), a -> !used.contains(a.getFightProp()));
            if (affix == null) return null;
            used.add(affix.getFightProp());
            append.add(affix.getId());
        }

        GameItem item = new GameItem(piece);
        item.setLevel(1);
        item.setLocked(true);
        item.setMainPropId(main.getId());
        item.getAppendPropIdList().clear();
        item.getAppendPropIdList().addAll(append);
        item.markAsDefinedReliquary(chosen);
        return item;
    }

    private static ReliquaryAffixData pickAffix(
            int depotId, java.util.function.Predicate<ReliquaryAffixData> filter) {
        var list = new WeightedList<ReliquaryAffixData>();
        for (var affix : GameData.getReliquaryAffixDataMap().values()) {
            if (affix.getDepotId() == depotId && affix.getWeight() > 0 && filter.test(affix)) {
                list.add(affix.getWeight(), affix);
            }
        }
        return list.size() == 0 ? null : list.next();
    }

    // ---------------------------------------------------------------- Extraction

    public static void handleExtract(Player player, byte[] payload, int sequence) {
        ExtractReq req = null;
        int retcode = RET_FAIL;
        try {
            req = parseExtract(payload);
            synchronized (player.getInventory()) {
                retcode = extract(player, req) ? RET_SUCC : RET_FAIL;
            }
        } catch (IOException | RuntimeException e) {
            Grasscutter.getLogger().debug("Artifact Transmuter extraction rejected", e);
        }
        if (retcode == RET_SUCC) sendState(player);
        player.sendPacket(
                req == null
                        ? new PacketReliquaryOfferExtractRsp(sequence, retcode, 0, List.of(), List.of())
                        : new PacketReliquaryOfferExtractRsp(
                                sequence, retcode, req.scheduleId(), req.guids(), req.items()));
    }

    private static boolean extract(Player player, ExtractReq req) {
        var c = Config.get();
        var st = state(player);
        var inv = player.getInventory();
        int perCycle = c.value(OFFERING, 4);
        if (req.scheduleId() != st.scheduleId || st.extractedThisCycle >= perCycle) return false;
        if (req.guids().size() > c.value(OFFERING, 2) || req.items().size() > 64) return false;

        var curve = c.values(OFFERING, 5);
        var relics = new ArrayList<GameItem>();
        var seen = new HashSet<Long>();
        double gained = 0;
        for (long guid : req.guids()) {
            var relic = inv.getItemByGuid(guid);
            if (!seen.add(guid)
                    || relic == null
                    || relic.getItemType() != ItemType.ITEM_RELIQUARY
                    || relic.isLocked()
                    || relic.getEquipCharacter() != 0) return false;
            if (relic.getItemData().getRankLevel() != c.value(OFFERING, 0)
                    || relic.getLevel() < c.value(OFFERING, 1)
                    || relic.getLevel() > curve.size()) return false;
            gained += curve.get(relic.getLevel() - 1);
            relics.add(relic);
        }
        var materials = c.offeringMaterials();
        var costs = new TreeMap<Integer, Integer>();
        for (var item : req.items()) {
            if (item.getCount() == 0) continue;
            if (item.getCount() < 0 || !materials.containsKey(item.getId())) return false;
            costs.merge(item.getId(), item.getCount(), Math::addExact);
        }
        for (var cost : costs.entrySet()) {
            if (inv.getItemCountById(cost.getKey()) < cost.getValue()) return false;
            gained += cost.getValue() * materials.get(cost.getKey());
        }
        if (!(gained > 0) || !Double.isFinite(gained)) return false;

        double total = st.progress + gained;
        int cap = c.value(OFFERING, 3);
        int count = (int) Math.floor(total / cap);
        if (count > perCycle - st.extractedThisCycle) return false;

        if (count > 0
                && !inv.addItem(
                        new GameItem(c.value(PURCHASE, 3), count), ActionReason.ReliquaryOffering))
            return false;
        var payment = costs.entrySet().stream().map(e -> new ItemParamData(e.getKey(), e.getValue())).toList();
        inv.payItems(payment, 1, ActionReason.ReliquaryOffering);
        for (var relic : relics) inv.removeItem(relic);
        st.progress = total - (double) count * cap;
        st.extractedThisCycle += count;
        player.save();
        return true;
    }

    // ---------------------------------------------------------------- Wire format

    static DefineReq parseDefine(byte[] payload) throws IOException {
        var in = CodedInputStream.newInstance(payload);
        int config = 0, schedule = 0, slot = 0, main = 0;
        var subs = new ArrayList<Integer>();
        for (int tag; (tag = in.readTag()) != 0; ) {
            switch (tag) {
                case (5 << 3) | WireFormat.WIRETYPE_LENGTH_DELIMITED -> {
                    int limit = in.pushLimit(in.readRawVarint32());
                    while (in.getBytesUntilLimit() > 0) subs.add(in.readUInt32());
                    in.popLimit(limit);
                }
                case (5 << 3) | WireFormat.WIRETYPE_VARINT -> subs.add(in.readUInt32());
                case (9 << 3) -> slot = in.readUInt32();
                case (11 << 3) -> config = in.readUInt32();
                case (13 << 3) -> schedule = in.readUInt32();
                case (14 << 3) -> main = in.readUInt32();
                default -> in.skipField(tag);
            }
        }
        return new DefineReq(config, schedule, slot, main, subs);
    }

    static ExtractReq parseExtract(byte[] payload) throws IOException {
        var in = CodedInputStream.newInstance(payload);
        int schedule = 0;
        var guids = new ArrayList<Long>();
        var items = new ArrayList<ItemParamData>();
        for (int tag; (tag = in.readTag()) != 0; ) {
            switch (tag) {
                case (5 << 3) | WireFormat.WIRETYPE_LENGTH_DELIMITED -> {
                    int limit = in.pushLimit(in.readRawVarint32());
                    while (in.getBytesUntilLimit() > 0) guids.add(in.readUInt64());
                    in.popLimit(limit);
                }
                case (5 << 3) | WireFormat.WIRETYPE_VARINT -> guids.add(in.readUInt64());
                case (9 << 3) -> schedule = in.readUInt32();
                case (11 << 3) | WireFormat.WIRETYPE_LENGTH_DELIMITED -> {
                    int limit = in.pushLimit(in.readRawVarint32());
                    int id = 0, count = 0;
                    for (int t; (t = in.readTag()) != 0; ) {
                        if (t == (1 << 3)) id = in.readUInt32();
                        else if (t == (2 << 3)) count = in.readUInt32();
                        else in.skipField(t);
                    }
                    in.popLimit(limit);
                    items.add(new ItemParamData(id, count));
                }
                default -> in.skipField(tag);
            }
        }
        return new ExtractReq(schedule, guids, items);
    }

    // ---------------------------------------------------------------- Config

    /** Transmuter parameters from the constant and offer-purchase tables. */
    static final class Config {
        private static volatile Config instance;
        final Map<String, List<String>> constants = new HashMap<>();
        final Map<Integer, Purchase> purchases = new HashMap<>();

        static Config get() {
            if (instance == null) {
                synchronized (Config.class) {
                    if (instance == null) instance = load();
                }
            }
            return instance;
        }

        private static JsonArray rows(String name) {
            var path = FileUtils.getExcelPath(name + ".json");
            if (!Files.isRegularFile(path)) return new JsonArray();
            try {
                return JsonParser.parseString(Files.readString(path)).getAsJsonArray();
            } catch (IOException e) {
                throw new IllegalStateException("Unable to read " + name, e);
            }
        }

        private static Config load() {
            var c = new Config();
            for (var element : rows("ConstValueExcelConfigData")) {
                var row = element.getAsJsonObject();
                if (!row.has("name") || !row.has("value")) continue;
                var values = new ArrayList<String>();
                for (var v : row.getAsJsonArray("value")) values.add(v.getAsString());
                c.constants.put(row.get("name").getAsString(), values);
            }
            var gson = new Gson();
            for (var row : rows("ReliquaryOfferPurchaseExcelConfigData")) {
                var p = gson.fromJson(row, Purchase.class);
                c.purchases.put(p.id, p);
            }
            return c;
        }

        String param(String name, int index) {
            var values = constants.get(name);
            if (values == null || index >= values.size() || values.get(index).isBlank())
                throw new IllegalStateException("Missing transmuter constant " + name + "[" + index + "]");
            return values.get(index);
        }

        int value(String name, int index) {
            return Integer.parseInt(param(name, index));
        }

        List<Integer> values(String name, int index) {
            return Arrays.stream(param(name, index).split(";")).map(Integer::parseInt).toList();
        }

        /** Extraction materials: item id to progress per unit. */
        Map<Integer, Double> offeringMaterials() {
            var result = new HashMap<Integer, Double>();
            for (var part : param(OFFERING_ITEMS, 1).split(";")) {
                var p = part.split(",");
                result.put(Integer.parseInt(p[0]), Double.parseDouble(p[1]));
            }
            return result;
        }

        static final class Purchase {
            int id, offerSetId;
            List<Integer> flowerIds = List.of(),
                    featherIds = List.of(),
                    timepieceIds = List.of(),
                    gobletIds = List.of(),
                    circletIds = List.of(),
                    weights = List.of();

            List<Integer> items(int slot) {
                return switch (slot) {
                    case 1 -> flowerIds;
                    case 2 -> featherIds;
                    case 3 -> timepieceIds;
                    case 4 -> gobletIds;
                    case 5 -> circletIds;
                    default -> List.of();
                };
            }
        }
    }
}
