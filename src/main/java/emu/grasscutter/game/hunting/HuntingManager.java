package emu.grasscutter.game.hunting;

import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.GeneratedMessageV3;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.hunting.HuntingMonsterData;
import emu.grasscutter.data.excels.hunting.HuntingRefreshData;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.EntityMonster;
import emu.grasscutter.game.entity.GameEntity;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.GetCityHuntingOfferRspOuterClass.GetCityHuntingOfferRsp;
import emu.grasscutter.net.proto.HuntingFailNotifyOuterClass.HuntingFailNotify;
import emu.grasscutter.net.proto.HuntingOfferDataOuterClass.HuntingOfferData;
import emu.grasscutter.net.proto.HuntingOfferStateOuterClass.HuntingOfferState;
import emu.grasscutter.net.proto.HuntingPairOuterClass.HuntingPair;
import emu.grasscutter.net.proto.HuntingRevealClueNotifyOuterClass.HuntingRevealClueNotify;
import emu.grasscutter.net.proto.HuntingRevealFinalNotifyOuterClass.HuntingRevealFinalNotify;
import emu.grasscutter.net.proto.HuntingStartNotifyOuterClass.HuntingStartNotify;
import emu.grasscutter.net.proto.HuntingSuccessNotifyOuterClass.HuntingSuccessNotify;
import emu.grasscutter.net.proto.VisionTypeOuterClass.VisionType;
import emu.grasscutter.scripts.ScriptLoader;
import emu.grasscutter.scripts.data.SceneGroup;
import emu.grasscutter.scripts.data.SceneObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

import static emu.grasscutter.net.proto.RetcodeOuterClass.Retcode.*;

public final class HuntingManager {
    private static final int OVERWORLD = 3;
    static final LocalTime WEEKLY_RESET_TIME = LocalTime.of(4, 0);
    private static final int WEEKLY_LIMIT = 3;
    private static final int SPAWN_RADIUS = 120;
    private static final String FINAL = "HUNTING_CLUE_FINAL";
    private static final String GATHER = "HUNTING_CLUE_GATHER";
    private static final String MONSTER = "HUNTING_CLUE_MONSTER";

    public static class HuntingPoint extends SceneObject {}

    private final Player player;
    private GameEntity currentEntity;
    private HuntingPoint currentPoint;
    private int currentPointGroup;

    public HuntingManager(Player player) {
        this.player = player;
    }

    public synchronized int getWeeklyClaims() {
        var state = player.getHuntingProgress();
        updateWeek(state);
        return state.weeklyClaims;
    }

    public synchronized byte[] board(int cityId) throws IOException {
        var offers = offers(cityId).build();
        var state = player.getHuntingProgress();
        var bytes = new ByteArrayOutputStream(offers.getSerializedSize() + 24);
        var out = CodedOutputStream.newInstance(bytes);
        offers.writeTo(out);
        out.writeUInt32(3, nextRefreshTime());
        if (state.weeklyClaims > 0) {
            out.writeUInt32(5, state.weeklyClaims);
        }
        if (state.cityId == cityId && state.refreshId != 0) {
            out.writeMessage(10, activePair(state));
        }
        out.flush();
        return bytes.toByteArray();
    }

    public synchronized GetCityHuntingOfferRsp.Builder offers(int cityId) {
        var result = GetCityHuntingOfferRsp.newBuilder().setCityId(cityId);
        var state = player.getHuntingProgress();
        updateWeek(state);
        if (state.cityId == cityId && state.refreshId != 0) {
            result.addHuntingOfferList(offer(cityId, activePair(state), state.defeated
                    ? HuntingOfferState.HuntingOfferState_SUCC : HuntingOfferState.HuntingOfferState_STARTED));
        }

        var refreshes = GameData.getHuntingRefreshDataMap().values().stream()
                .filter(row -> row.getCityId() == cityId)
                .sorted(Comparator.comparingInt(HuntingRefreshData::getId)).toList();
        for (String difficulty : Arrays.asList(null, "HUNTING_DIFFICULTY_MEDIUM", "HUNTING_DIFFICULTY_HARD")) {
            var pool = refreshes.stream().filter(row -> Objects.equals(row.getDifficulty(), difficulty)).toList();
            if (pool.isEmpty()) {
                continue;
            }
            var refresh = pool.get((int) Math.floorMod(state.offerWeek / 7, (long) pool.size()));
            var monsters = GameData.getHuntingMonsterDataMap().values().stream()
                    .filter(row -> Arrays.stream(row.getCityList()).anyMatch(city -> city == cityId))
                    .filter(row -> Objects.equals(row.getDifficulty(), difficulty))
                    .sorted(Comparator.comparingInt(HuntingMonsterData::getId)).toList();
            if (monsters.isEmpty()) {
                continue;
            }
            int index = (int) Math.floorMod(state.offerWeek / 7 + state.weeklyClaims, (long) monsters.size());
            var pair = HuntingPair.newBuilder().setRefreshId(refresh.getId())
                    .setMonsterConfigId(monsters.get(index).getId()).build();
            if (!pair.equals(activePair(state)) && !state.claimedOffers.contains(offerKey(pair))) {
                result.addHuntingOfferList(offer(cityId, pair, HuntingOfferState.HuntingOfferState_UNSTARTED));
            }
        }
        return result;
    }

    public synchronized int accept(int cityId, HuntingPair pair) {
        var state = player.getHuntingProgress();
        updateWeek(state);
        if (state.refreshId != 0) {
            return RET_HUNTING_HAS_UNFINISHED_OFFER_VALUE;
        }
        if (offers(cityId).getHuntingOfferListList().stream().noneMatch(offer -> offer.getHuntingPair().equals(pair))) {
            return RET_HUNTING_NOT_TAKE_OFFER_VALUE;
        }
        if (state.weeklyClaims >= WEEKLY_LIMIT) {
            return RET_HUNTING_ALREADY_FINISH_OFFER_LIMIT_VALUE;
        }

        var refresh = GameData.getHuntingRefreshDataMap().get(pair.getRefreshId());
        var monster = GameData.getHuntingMonsterDataMap().get(pair.getMonsterConfigId());
        var region = GameData.getHuntingRegionDataMap().get(refresh.getRegionId());
        if (region == null || region.getDestinationGroup() == null) {
            return RET_FAIL_VALUE;
        }

        var groups = new ArrayList<Integer>();
        if (monster.getSearchPointNum() > 0 && region.getClueGroup() != null) {
            Arrays.stream(region.getClueGroup()).filter(id -> {
                var group = GameData.getHuntingGroupInfoDataMap().get(id);
                return group != null && (GATHER.equals(group.getPointType()) || MONSTER.equals(group.getPointType()));
            }).distinct().limit(monster.getSearchPointNum()).forEach(groups::add);
        }
        if (groups.size() != monster.getSearchPointNum() || region.getDestinationGroup().length == 0) {
            return RET_FAIL_VALUE;
        }
        int[] safeDestinations = region.getSafeDestinationGroup();
        groups.add(safeDestinations != null && safeDestinations.length > 0
                ? safeDestinations[0] : region.getDestinationGroup()[0]);
        state.cityId = cityId;
        state.refreshId = pair.getRefreshId();
        state.monsterConfigId = pair.getMonsterConfigId();
        state.groups = groups;
        player.save();
        return RET_SUCC_VALUE;
    }

    public synchronized int giveUp(HuntingPair pair) {
        var state = player.getHuntingProgress();
        if (state.refreshId == 0 || state.defeated || !activePair(state).equals(pair)) {
            return RET_HUNTING_NOT_TAKE_OFFER_VALUE;
        }
        clear(state);
        return RET_SUCC_VALUE;
    }

    public synchronized int claim(int cityId, HuntingPair pair) {
        var state = player.getHuntingProgress();
        updateWeek(state);
        if (!state.defeated || state.cityId != cityId || !activePair(state).equals(pair)) {
            return RET_HUNTING_NOT_TAKE_OFFER_VALUE;
        }
        var refresh = GameData.getHuntingRefreshDataMap().get(state.refreshId);
        var reward = refresh == null ? null : GameData.getRewardDataMap().get(refresh.getFinishRewardId());
        if (reward == null) {
            return RET_FAIL_VALUE;
        }
        var city = GameData.getReputationCityDataMap().get(cityId);
        int reputationItemId = city == null ? 0 : city.getVirtualItemId();
        for (var item : reward.getRewardItemList()) {
            if (item.getId() > 0 && item.getCount() > 0) {
                int count = item.getCount();
                // Older reward tables still contain the original city reputation amounts.
                if (item.getId() == reputationItemId && (count == 60 || count == 80 || count == 100)) {
                    count *= 2;
                }
                player.getInventory().addItem(item.getId(), count, ActionReason.HuntingOfferReward);
            }
        }
        state.weeklyClaims++;
        state.claimedOffers.add(offerKey(pair));
        clear(state);
        return RET_SUCC_VALUE;
    }

    public synchronized void tick() {
        var state = player.getHuntingProgress();
        if (state.refreshId == 0 || state.defeated || state.groups.isEmpty()) {
            return;
        }
        int now = (int) Instant.now().getEpochSecond();
        if (state.deadline != 0 && now >= state.deadline) {
            var pair = activePair(state);
            clear(state);
            send(PacketOpcodes.HuntingFailNotify, HuntingFailNotify.newBuilder().setHuntingPair(pair));
            return;
        }
        var scene = player.getScene();
        if (scene == null || scene.getId() != OVERWORLD || scene.getWorld().getHost() != player) {
            return;
        }
        int groupId = state.groups.get(state.clueCount);
        var point = pointFor(groupId);
        if (point == null) {
            return;
        }
        if (state.deadline == 0) {
            var refresh = GameData.getHuntingRefreshDataMap().get(state.refreshId);
            var region = GameData.getHuntingRegionDataMap().get(refresh.getRegionId());
            float[] center = region.getCenterPosList();
            if (player.getPosition().computeDistance(new Position(center[0], center[1], center[2]))
                    > region.getCenterRadius()) {
                return;
            }
            var monster = GameData.getHuntingMonsterDataMap().get(state.monsterConfigId);
            state.deadline = now + monster.getLimitTime();
            player.save();
            send(PacketOpcodes.HuntingStartNotify, HuntingStartNotify.newBuilder()
                    .setHuntingPair(activePair(state)).setEndTime(state.deadline).setCluePosition(point.pos.toProto()));
        }
        if (player.getPosition().computeDistance(point.pos) <= SPAWN_RADIUS
                && (currentEntity == null || scene.getEntityById(currentEntity.getId()) != currentEntity)) {
            var group = scene.getScriptManager().getGroupById(groupId);
            if (group != null) {
                refresh(scene, group);
            }
        }
    }

    public synchronized void refresh(Scene scene, SceneGroup group) {
        var state = player.getHuntingProgress();
        if (scene != player.getScene() || scene.getWorld().getHost() != player
                || state.deadline == 0 || state.defeated || state.groups.isEmpty()
                || state.groups.get(state.clueCount) != group.id
                || currentEntity != null && scene.getEntityById(currentEntity.getId()) == currentEntity) {
            return;
        }
        var point = pointFor(group.id);
        var info = GameData.getHuntingGroupInfoDataMap().get(group.id);
        if (point == null || info == null || player.getPosition().computeDistance(point.pos) > SPAWN_RADIUS) {
            return;
        }

        if (GATHER.equals(info.getPointType())) {
            var clue = GameData.getHuntingClueGatherDataMap().values().stream()
                    .filter(row -> row.isClueGather() && contains(info.getRefIndex(), row.getGatherGroupId()))
                    .min(Comparator.comparingInt(row -> row.getId())).orElse(null);
            var gather = clue == null ? null : GameData.getGatherDataMap().get(clue.getGatherId());
            if (gather == null) {
                return;
            }
            var gadget = new EntityGadget(scene, gather.getGadgetId(), point.pos, point.rot);
            gadget.setPointType(clue.getGatherId());
            gadget.buildContent();
            currentEntity = gadget;
        } else {
            var target = GameData.getHuntingMonsterDataMap().get(state.monsterConfigId);
            int monsterId = target.getMonsterId();
            if (MONSTER.equals(info.getPointType())) {
                var clue = GameData.getHuntingClueMonsterDataMap().values().stream()
                        .filter(row -> row.isClueMonster() && contains(info.getRefIndex(), row.getMonsterGroupId()))
                        .min(Comparator.comparingInt(row -> row.getId())).orElse(null);
                if (clue == null) {
                    return;
                }
                monsterId = clue.getMonsterId();
            } else if (!FINAL.equals(info.getPointType())) {
                return;
            }
            var monster = GameData.getMonsterDataMap().get(monsterId);
            if (monster == null) {
                return;
            }
            var worldLevel = GameData.getWorldLevelDataMap().get(scene.getWorld().getWorldLevel());
            int level = worldLevel == null ? target.getLevel() : worldLevel.getMonsterLevel();
            currentEntity = new EntityMonster(scene, monster, point.pos, point.rot, level);
        }
        currentEntity.setGroupId(group.id);
        currentEntity.setBlockId(group.block_id);
        currentEntity.setConfigId(point.config_id);
        scene.addEntity(currentEntity);
    }

    public synchronized void onEntityFinished(GameEntity entity) {
        var state = player.getHuntingProgress();
        if (currentEntity != entity || state.refreshId == 0 || state.defeated) {
            return;
        }
        currentEntity = null;
        var pair = activePair(state);
        int previousGroup = entity.getGroupId();
        if (state.clueCount == state.groups.size() - 1) {
            state.defeated = true;
            player.save();
            send(PacketOpcodes.HuntingSuccessNotify, HuntingSuccessNotify.newBuilder().setHuntingPair(pair));
            return;
        }

        state.clueCount++;
        player.save();
        var next = pointFor(state.groups.get(state.clueCount));
        if (next == null) {
            return;
        }
        if (state.clueCount == state.groups.size() - 1) {
            send(PacketOpcodes.HuntingRevealFinalNotify, HuntingRevealFinalNotify.newBuilder()
                    .setFinishedGroupId(previousGroup).setHuntingPair(pair).setFinalPosition(next.pos.toProto()));
        } else {
            send(PacketOpcodes.HuntingRevealClueNotify, HuntingRevealClueNotify.newBuilder()
                    .setFinishedGroupId(previousGroup).setHuntingPair(pair)
                    .setFinishClueCount(state.clueCount).setCluePosition(next.pos.toProto()));
        }
    }

    public synchronized boolean isClueGadget(GameEntity entity) {
        return currentEntity == entity && entity instanceof EntityGadget;
    }

    private HuntingPoint pointFor(int groupId) {
        if (groupId != currentPointGroup) {
            var group = SceneGroup.of(groupId).load(OVERWORLD);
            var bindings = group.getBindings();
            var points = ScriptLoader.getSerializer().toList(HuntingPoint.class, bindings.get("points"));
            currentPoint = points.isEmpty() ? null : points.get(0);
            currentPointGroup = groupId;
        }
        return currentPoint;
    }

    private void clear(HuntingProgress state) {
        if (currentEntity != null) {
            currentEntity.getScene().removeEntity(currentEntity, VisionType.VisionType_VISION_REMOVE);
            currentEntity = null;
        }
        state.cityId = 0;
        state.refreshId = 0;
        state.monsterConfigId = 0;
        state.deadline = 0;
        state.clueCount = 0;
        state.defeated = false;
        state.groups = new ArrayList<>();
        player.save();
    }

    public static int nextRefreshTime() {
        return (int) currentWeek().plusWeeks(1).atTime(WEEKLY_RESET_TIME)
                .atZone(ZoneId.systemDefault()).toEpochSecond();
    }

    static LocalDate currentWeek() {
        return ZonedDateTime.now().minusHours(WEEKLY_RESET_TIME.getHour()).toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    private static void updateWeek(HuntingProgress state) {
        long week = currentWeek().toEpochDay();
        if (state.offerWeek != week) {
            state.offerWeek = week;
            state.weeklyClaims = 0;
            state.claimedOffers.clear();
        }
    }

    private void send(int opcode, GeneratedMessageV3.Builder<?> proto) {
        var packet = new BasePacket(opcode);
        packet.setData(proto);
        player.sendPacket(packet);
    }

    private static HuntingPair activePair(HuntingProgress state) {
        return HuntingPair.newBuilder().setRefreshId(state.refreshId).setMonsterConfigId(state.monsterConfigId).build();
    }

    private static HuntingOfferData offer(int cityId, HuntingPair pair, HuntingOfferState state) {
        return HuntingOfferData.newBuilder().setCityId(cityId).setHuntingPair(pair).setState(state).build();
    }

    private static long offerKey(HuntingPair pair) {
        return ((long) pair.getRefreshId() << 32) | Integer.toUnsignedLong(pair.getMonsterConfigId());
    }

    private static boolean contains(int[] values, int value) {
        return Arrays.stream(values).anyMatch(entry -> entry == value);
    }
}
