package emu.grasscutter.game.combine;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.*;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.CombineData;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.inventory.ItemType;
import emu.grasscutter.game.managers.ResinManager;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.net.proto.RetcodeOuterClass;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.*;
import emu.grasscutter.server.packet.send.*;
import emu.grasscutter.utils.Utils;
import it.unimi.dsi.fastutil.ints.*;
import java.util.*;

public class CombineManger extends BaseGameSystem {
    private static final Int2ObjectMap<List<Integer>> reliquaryDecomposeData =
            new Int2ObjectOpenHashMap<>();

    public CombineManger(GameServer server) {
        super(server);
    }

    public static void initialize() {
        // Read the data we need for strongbox.
        try {
            DataLoader.loadList("ReliquaryDecompose.json", ReliquaryDecomposeEntry.class)
                    .forEach(
                            entry -> {
                                reliquaryDecomposeData.put(entry.getConfigId(), entry.getItems());
                            });
            Grasscutter.getLogger()
                    .debug("Loaded {} reliquary decompose entries.", reliquaryDecomposeData.size());
        } catch (Exception ex) {
            Grasscutter.getLogger().error("Unable to load reliquary decompose data.", ex);
        }
    }

    public boolean unlockCombineDiagram(Player player, int combineId) {
        if (!player.getUnlockedCombines().add(combineId)) {
            return false; // Already unlocked
        }
        // Tell the client that this diagram is now unlocked and add the unlocked item to the player.
        player.sendPacket(new PacketCombineFormulaDataNotify(combineId));
        return true;
    }

    public CombineResult combineItem(Player player, int cid, int count) {
        // check config exist
        if (!GameData.getCombineDataMap().containsKey(cid)) {
            player.getWorld().getHost().sendPacket(new PacketCombineRsp());
            return null;
        }

        // The count comes straight off the wire. A negative one inverts payItems, refunding the
        // materials and the mora instead of charging for them.
        if (count <= 0) {
            player.sendPacket(new PacketCombineRsp());
            return null;
        }

        CombineData combineData = GameData.getCombineDataMap().get(cid);

        if (combineData.getPlayerLevel() > player.getLevel()) {
            return null;
        }

        if (combineData.getResultItemId() == ResinManager.CONDENSED_RESIN_ITEM_ID) {
            synchronized (player.getResinManager()) {
                if (!combineData.isDefaultShow() && !player.getUnlockedCombines().contains(cid)) {
                    player.sendPacket(new PacketCombineRsp(Retcode.RET_COMBINE_IS_LOCKED_VALUE));
                    return null;
                }
                int held = player.getInventory().getItemCountById(ResinManager.CONDENSED_RESIN_ITEM_ID);
                if (count > (ResinManager.MAX_CONDENSED_RESIN - held) / combineData.getResultItemCount()) {
                    player.sendPacket(new PacketCombineRsp(Retcode.RET_COMBINE_COUNT_TOO_LARGE_VALUE));
                    return null;
                }
                return performCombine(player, combineData, count);
            }
        }

        return performCombine(player, combineData, count);
    }

    private CombineResult performCombine(Player player, CombineData combineData, int count) {
        // consume items
        List<ItemParamData> material = new ArrayList<>(combineData.getMaterialItems());
        material.add(new ItemParamData(202, combineData.getScoinCost()));

        // only pay once the whole output fits in the bag
        long total = (long) combineData.getResultItemCount() * count;
        var output = GameData.getItemDataMap().get(combineData.getResultItemId());
        if (output == null || total <= 0 || total > Integer.MAX_VALUE) {
            player.sendPacket(new PacketCombineRsp(Retcode.RET_COMBINE_COUNT_TOO_LARGE_VALUE));
            return null;
        }
        int held = player.getInventory().getItemCountById(combineData.getResultItemId());
        if (output.getStackLimit() > 1 && held + total > output.getStackLimit()) {
            player.sendPacket(new PacketCombineRsp(Retcode.RET_ITEM_EXCEED_LIMIT_VALUE));
            return null;
        }

        boolean success = player.getInventory().payItems(material, count, ActionReason.Combine);

        // abort if not enough material - this said "abort" but fell through to hand out the
        // result anyway, so crafting worked with no materials at all
        if (!success) {
            player.sendPacket(
                    new PacketCombineRsp(RetcodeOuterClass.Retcode.RET_ITEM_COMBINE_COUNT_NOT_ENOUGH_VALUE));
            return null;
        }

        // make the result
        player
                .getInventory()
                .addItem(combineData.getResultItemId(), combineData.getResultItemCount() * count);

        CombineResult result = new CombineResult();
        result.setMaterial(List.of());
        result.setResult(
                List.of(
                        new ItemParamData(
                                combineData.getResultItemId(), combineData.getResultItemCount() * count)));
        // TODO lucky characters
        result.setExtra(List.of());
        result.setBack(List.of());

        return result;
    }

    public synchronized void decomposeReliquaries(
            Player player, int configId, int count, List<Long> input) {
        List<Integer> possibleDrops = reliquaryDecomposeData.get(configId);
        if (possibleDrops == null || possibleDrops.isEmpty()
                || count <= 0 || input.size() % 3 != 0 || count != input.size() / 3
                || new HashSet<>(input).size() != input.size()) {
            player.sendPacket(
                    new PacketReliquaryDecomposeRsp(Retcode.RET_RELIQUARY_DECOMPOSE_PARAM_ERROR));
            return;
        }

        var inventory = player.getInventory();
        for (long guid : input) {
            GameItem artifact = inventory.getItemByGuid(guid);
            if (artifact == null || artifact.getItemType() != ItemType.ITEM_RELIQUARY
                    || artifact.getItemData().getRankLevel() != 5 || !artifact.isDestroyable()) {
                player.sendPacket(
                        new PacketReliquaryDecomposeRsp(Retcode.RET_RELIQUARY_DECOMPOSE_PARAM_ERROR));
                return;
            }
        }

        List<GameItem> rewards = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rewards.add(new GameItem(Utils.drawRandomListElement(possibleDrops), 1));
        }

        for (long guid : input) {
            inventory.removeItem(guid);
        }

        List<Long> resultItems = new ArrayList<>(count);
        for (GameItem reward : rewards) {
            inventory.addItem(reward);
            resultItems.add(reward.getGuid());
        }

        // Send packet.
        player.sendPacket(new PacketReliquaryDecomposeRsp(resultItems));
    }
}
