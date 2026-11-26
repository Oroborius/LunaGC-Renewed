package emu.grasscutter.game.widget;

import com.google.protobuf.CodedOutputStream;
import dev.morphia.annotations.Entity;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.InterOpTypeOuterClass.InterOpType;
import emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.packet.send.PacketGadgetInteractRsp;
import emu.grasscutter.server.packet.send.PacketServerGlobalValueChangeNotify;
import emu.grasscutter.net.proto.VisionTypeOuterClass.VisionType;
import emu.grasscutter.utils.FileUtils;
import emu.grasscutter.utils.JsonUtils;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

@Entity
public class ParametricTransformer {
    private static final int MATERIAL_ID = 220021;
    public static final int GADGET_ID = 70500020;
    private static final int REQUIRED_VALUE = 150;
    private static final int REQUIRED_CHARGES = 18;
    private static final int CHARGING_STATE = 201;
    private static final String PROGRESS_VALUE = "MiracleRing_Progress";
    private static final int COOLDOWN_SECONDS = (6 * 24 + 22) * 60 * 60;
    private static final int REWARD_ROLLS = 6;

    private int usableAt;
    private int charges;
    private List<Integer> pendingDrops = new ArrayList<>();
    private transient EntityGadget gadget;
    private transient long lastCharge;

    private static class Ingredient {
        int itemId;
        int miracleValue;
        List<String> miracleTag;
    }

    private static class Reward {
        String miracleTag;
        List<Integer> dropId;
    }

    private static class Tables {
        private static final Map<Integer, Ingredient> INGREDIENTS = new HashMap<>();
        private static final int MAX_INGREDIENT_VALUE;
        static {
            int max = 0;
            for (var ingredient : readTable("MiracleRingExcelConfigData.json", Ingredient[].class)) {
                INGREDIENTS.put(ingredient.itemId, ingredient);
                max = Math.max(max, ingredient.miracleValue);
            }
            MAX_INGREDIENT_VALUE = max;
        }
        private static final List<Reward> REWARDS =
                Arrays.asList(readTable("MiracleRingDropExcelConfigData.json", Reward[].class));

        private static <T> T readTable(String filename, Class<T> type) {
            try {
                return JsonUtils.decode(Files.readString(FileUtils.getResourcePath("ExcelBinOutput/" + filename)), type);
            } catch (IOException e) {
                throw new IllegalStateException("Could not load Transformer data " + filename, e);
            }
        }
    }

    public int place(Player player, Position position, Position rotation) {
        var scene = player.getScene();
        if (scene == null || scene.getSceneType() != SceneType.SCENE_WORLD
                || player.getInventory().getItemById(MATERIAL_ID) == null
                || !GameData.getGadgetDataMap().containsKey(GADGET_ID)) {
            return Retcode.RET_FAIL_VALUE;
        }
        if (charges >= REQUIRED_CHARGES && !pendingDrops.isEmpty()) {
            sendData(player);
            return Retcode.RET_MIRACLE_RING_REWARD_NOT_TAKEN_VALUE;
        }
        if (usableAt > now()) {
            sendData(player);
            return Retcode.RET_MIRACLE_RING_CD_VALUE;
        }
        if (gadget != null && gadget.getScene() == scene && scene.getEntityById(gadget.getId()) == gadget) {
            return Retcode.RET_MIRACLE_RING_HAS_CREATED_VALUE;
        }
        if (!near(position, player.getPosition(), 5) || !Float.isFinite(rotation.getX())
                || !Float.isFinite(rotation.getY()) || !Float.isFinite(rotation.getZ())) {
            return Retcode.RET_FAIL_VALUE;
        }
        removeGadget(player);
        gadget = new EntityGadget(scene, GADGET_ID, position, rotation);
        gadget.setOwner(player.getTeamManager().getCurrentAvatarEntity());
        gadget.buildContent();
        scene.addEntity(gadget);
        if (!pendingDrops.isEmpty()) {
            gadget.updateState(CHARGING_STATE);
            sendProgress();
        }
        sendData(player);
        return Retcode.RET_SUCC_VALUE;
    }

    public int retrieve(Player player) {
        if (gadget == null) {
            return Retcode.RET_MIRACLE_RING_HAS_NOT_CREATED_VALUE;
        }
        removeGadget(player);
        sendData(player);
        return Retcode.RET_SUCC_VALUE;
    }

    public int deliver(Player player, int entityId, Map<Integer, Integer> materials) {
        if (!canInteract(player, entityId)) {
            return Retcode.RET_MIRACLE_RING_HAS_NOT_CREATED_VALUE;
        }
        if (!pendingDrops.isEmpty()) {
            return Retcode.RET_MIRACLE_RING_DELIVER_EXCEED_VALUE;
        }
        var costs = new ArrayList<ItemParamData>();
        var weights = new HashMap<String, Integer>();
        int value = 0;
        for (var entry : materials.entrySet()) {
            var ingredient = Tables.INGREDIENTS.get(entry.getKey());
            int count = entry.getValue();
            if (ingredient == null || count < 1 || count > REQUIRED_VALUE) {
                return Retcode.RET_MIRACLE_RING_NOT_DELIVER_VALUE;
            }
            int points = count * ingredient.miracleValue;
            value += points;
            costs.add(new ItemParamData(ingredient.itemId, count));
            for (String tag : ingredient.miracleTag) {
                weights.merge(tag, points, Integer::sum);
            }
        }
        if (value < REQUIRED_VALUE) {
            return Retcode.RET_MIRACLE_RING_VALUE_NOT_ENOUGH_VALUE;
        }
        if (value >= REQUIRED_VALUE + Tables.MAX_INGREDIENT_VALUE) {
            return Retcode.RET_MIRACLE_RING_DELIVER_EXCEED_VALUE;
        }
        var drops = rollDrops(weights);
        if (drops.isEmpty() || !player.getInventory().payItems(costs)) {
            return Retcode.RET_MIRACLE_RING_NOT_DELIVER_VALUE;
        }
        pendingDrops = drops;
        charges = 0;
        lastCharge = 0;
        gadget.updateState(CHARGING_STATE);
        player.save();
        sendData(player);
        return Retcode.RET_SUCC_VALUE;
    }

    public void charge(Player player, EntityGadget target) {
        long time = System.currentTimeMillis();
        if (target != gadget || pendingDrops.isEmpty() || charges >= REQUIRED_CHARGES
                || time - lastCharge < 400) {
            return;
        }
        lastCharge = time;
        charges++;
        sendProgress();
        if (charges == REQUIRED_CHARGES) {
            usableAt = now() + COOLDOWN_SECONDS;
            player.save();
            grantReward(player);
        }
    }

    private void sendProgress() {
        gadget.getGlobalAbilityValues().put(PROGRESS_VALUE, (float) charges);
        gadget.getScene().broadcastPacket(
                new PacketServerGlobalValueChangeNotify(gadget, PROGRESS_VALUE, charges));
    }

    public int takeReward(Player player, int entityId) {
        if (pendingDrops.isEmpty()) {
            return usableAt > now() ? Retcode.RET_SUCC_VALUE : Retcode.RET_MIRACLE_RING_NOT_DELIVER_VALUE;
        }
        if (charges < REQUIRED_CHARGES || (gadget != null && !canInteract(player, entityId))) {
            return Retcode.RET_MIRACLE_RING_NOT_DELIVER_VALUE;
        }
        return grantReward(player);
    }

    private int grantReward(Player player) {
        List<GameItem> rewards = new ArrayList<>();
        for (int id : pendingDrops) {
            rewards.addAll(player.getServer().getDropSystem().rollRewardTable(id));
        }
        if (rewards.isEmpty()) {
            return Retcode.RET_FAIL_VALUE;
        }
        player.getInventory().addItems(rewards, ActionReason.ActionMiracleRingReward);
        pendingDrops.clear();
        charges = 0;
        player.save();
        removeGadget(player);
        sendData(player);
        send(player, PacketOpcodes.MiracleRingDropResultNotify, 13, usableAt);
        return Retcode.RET_SUCC_VALUE;
    }

    public void onSceneEntered(Player player) {
        synchronized (player) {
            if (gadget != null && gadget.getScene() != player.getScene()) {
                removeGadget(player);
            }
            if (charges >= REQUIRED_CHARGES && !pendingDrops.isEmpty()) {
                grantReward(player);
            } else {
                sendData(player);
            }
        }
    }

    public void interact(Player player, int entityId, InterOpType operation) {
        if (canInteract(player, entityId)) {
            player.sendPacket(new PacketGadgetInteractRsp(
                    gadget, InteractType.InteractType_INTERACT_MIRACLE_RING, operation));
        } else {
            player.sendPacket(new PacketGadgetInteractRsp(
                    entityId, GADGET_ID, InteractType.InteractType_INTERACT_MIRACLE_RING,
                    Retcode.RET_MIRACLE_RING_NOT_YOURS_VALUE));
        }
    }

    public void sendData(Player player) {
        send(player, PacketOpcodes.MiracleRingDataNotify,
                6, gadget == null ? 0 : gadget.getId(),
                8, charges >= REQUIRED_CHARGES ? 1 : 0,
                11, charges,
                14, usableAt > now() ? usableAt : 0);
    }

    public void removeGadget(Player player) {
        if (gadget != null) {
            int id = gadget.getId();
            gadget.getScene().removeEntity(gadget, VisionType.VisionType_VISION_REMOVE);
            gadget = null;
            send(player, PacketOpcodes.MiracleRingDestroyNotify, 10, id);
        }
    }

    private boolean canInteract(Player player, int id) {
        return gadget != null && gadget.getId() == id && gadget.getScene() == player.getScene()
                && near(player.getPosition(), gadget.getPosition(), 12);
    }

    private static boolean near(Position first, Position second, int range) {
        return first.computeDistance(second) <= range;
    }

    private static List<Integer> rollDrops(Map<String, Integer> weights) {
        var drops = new ArrayList<Integer>(REWARD_ROLLS);
        int total = Tables.REWARDS.stream().mapToInt(reward -> 150 + weights.getOrDefault(reward.miracleTag, 0)).sum();
        for (int i = 0; i < REWARD_ROLLS; i++) {
            int roll = ThreadLocalRandom.current().nextInt(total);
            for (var reward : Tables.REWARDS) {
                roll -= 150 + weights.getOrDefault(reward.miracleTag, 0);
                if (roll < 0) {
                    drops.add(reward.dropId.getFirst());
                    break;
                }
            }
        }
        return drops;
    }

    public static void send(Player player, int opcode, int... fields) {
        var bytes = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(bytes);
        try {
            for (int i = 0; i < fields.length; i += 2) {
                if (fields[i + 1] != 0) {
                    output.writeInt32(fields[i], fields[i + 1]);
                }
            }
            output.flush();
        } catch (IOException e) {
            throw new IllegalStateException("Could not encode Transformer packet", e);
        }
        var packet = new BasePacket(opcode);
        packet.setData(bytes.toByteArray());
        player.sendPacket(packet);
    }

    private static int now() {
        return (int) (System.currentTimeMillis() / 1000);
    }
}
