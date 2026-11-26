package emu.grasscutter.game.managers.cooking;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.CompoundData;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.player.*;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.net.proto.CompoundQueueDataOuterClass.CompoundQueueData;
import emu.grasscutter.net.proto.GetCompoundDataReqOuterClass.GetCompoundDataReq;
import emu.grasscutter.net.proto.ItemParamOuterClass.ItemParam;
import emu.grasscutter.net.proto.PlayerCompoundMaterialReqOuterClass.PlayerCompoundMaterialReq;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.TakeCompoundOutputReqOuterClass.TakeCompoundOutputReq;
import emu.grasscutter.server.packet.send.*;
import emu.grasscutter.utils.Utils;
import java.util.*;

public class CookingCompoundManager extends BasePlayerManager {
    private static Set<Integer> defaultUnlockedCompounds;
    private static Map<Integer, Set<Integer>> compoundGroups;
    // TODO:bind it to player
    private static Set<Integer> unlocked;

    public CookingCompoundManager(Player player) {
        super(player);
    }

    public static void initialize() {
        defaultUnlockedCompounds = new HashSet<>();
        compoundGroups = new HashMap<>();
        GameData.getCompoundDataMap()
                .forEach(
                        (id, compound) -> {
                            if (compound.isDefaultUnlocked()) {
                                defaultUnlockedCompounds.add(id);
                            }
                            compoundGroups.computeIfAbsent(compound.getGroupId(), gid -> new HashSet<>()).add(id);
                        });
        // TODO:Because we haven't implemented fishing feature,unlock all compounds related to
        // fish.Besides,it should be bound to player rather than manager.
        unlocked = new HashSet<>(defaultUnlockedCompounds);
        if (compoundGroups.containsKey(3)) // Avoid NPE from Resources error
        unlocked.addAll(compoundGroups.get(3));
    }

    private synchronized List<CompoundQueueData> getCompoundQueueData() {
        List<CompoundQueueData> compoundQueueData =
                new ArrayList<>(player.getActiveCookCompounds().size());
        int currentTime = Utils.getCurrentSeconds();
        for (var item : player.getActiveCookCompounds().values()) {
            compoundQueueData.add(queueData(item, currentTime));
        }
        return compoundQueueData;
    }

    private static CompoundQueueData queueData(ActiveCookCompoundData queue, int now) {
        // In 7.0 field 15 is the next finish time and field 7 is the waiting count.
        return CompoundQueueData.newBuilder()
                .setCompoundId(queue.getCompoundId())
                .setWaitcount(queue.getOutputTime(now))
                .setECICJPBDGOC(queue.getOutputCount(now))
                .setLINALGNMBCF(queue.getWaitCount(now))
                .build();
    }

    public synchronized void handleGetCompoundDataReq(GetCompoundDataReq req) {
        player.sendPacket(new PacketGetCompoundDataRsp(unlocked, getCompoundQueueData()));
    }

    public synchronized void handlePlayerCompoundMaterialReq(PlayerCompoundMaterialReq req) {
        int id = req.getCompoundId(), count = req.getCount();
        CompoundData compound = GameData.getCompoundDataMap().get(id);
        var activeCompounds = player.getActiveCookCompounds();

        // check whether the compound is available
        // TODO:add other compounds,see my pr for detail
        if (compound == null || !unlocked.contains(id) || count <= 0) {
            player.sendPacket(new PacketPlayerCompoundMaterialRsp(Retcode.RET_FAIL_VALUE));
            return;
        }
        // check whether the queue is full
        var queue = activeCompounds.get(id);
        int queued = queue == null ? 0 : queue.getTotalCount();
        if (count > compound.getQueueSize() - queued) {
            player.sendPacket(new PacketPlayerCompoundMaterialRsp(Retcode.RET_COMPOUND_QUEUE_FULL_VALUE));
            return;
        }
        // try to consume raw materials
        if (!player.getInventory().payItems(compound.getInputVec(), count)) {
            // TODO:I'm not sure whether retcode is correct.
            player.sendPacket(
                    new PacketPlayerCompoundMaterialRsp(Retcode.RET_ITEM_COUNT_NOT_ENOUGH_VALUE));
            return;
        }
        ActiveCookCompoundData c;
        int currentTime = Utils.getCurrentSeconds();
        if (queue != null) {
            c = queue;
            c.addCompound(count, currentTime);
        } else {
            c = new ActiveCookCompoundData(id, compound.getCostTime(), count, currentTime);
            activeCompounds.put(id, c);
        }
        player.save();
        player.sendPacket(new PacketPlayerCompoundMaterialRsp(queueData(c, currentTime)));
    }

    public synchronized void handleTakeCompoundOutputReq(TakeCompoundOutputReq req) {
        int groupId = req.getCompoundGroupId();
        var activeCompounds = player.getActiveCookCompounds();
        int now = Utils.getCurrentSeconds();
        // check available queues
        boolean success = false;
        Map<Integer, GameItem> allRewards = new HashMap<>();
        Set<Integer> compounds = compoundGroups.getOrDefault(groupId, Set.of());
        int compoundId = req.getCompoundId();
        if (req.getIsClaimAll()) {
            compounds = Set.copyOf(activeCompounds.keySet());
        } else if (compoundId != 0) {
            compounds = groupId == 0 || compounds.contains(compoundId)
                    ? Set.of(compoundId)
                    : Set.of();
        }
        for (int id : compounds) {
            var queue = activeCompounds.get(id);
            var compound = GameData.getCompoundDataMap().get(id);
            if (queue == null || compound == null) continue;
            int quantity = queue.takeCompound(now);
            if (queue.getTotalCount() == 0) activeCompounds.remove(id);
            if (quantity == 0) continue;
            List<ItemParamData> rewards = compound.getOutputVec();
            for (var i : rewards) {
                if (i.getId() == 0) continue;
                if (allRewards.containsKey(i.getId())) {
                    GameItem item = allRewards.get(i.getId());
                    item.setCount(item.getCount() + i.getCount() * quantity);
                } else {
                    allRewards.put(i.getId(), new GameItem(i.getId(), i.getCount() * quantity));
                }
            }
            success = true;
        }
        // give player the rewards
        if (success) {
            player.getInventory().addItems(allRewards.values(), ActionReason.Compound);
            player.save();
            player.sendPacket(
                    new PackageTakeCompoundOutputRsp(
                            allRewards.values().stream()
                                    .map(
                                            i ->
                                                    ItemParam.newBuilder()
                                                            .setItemId(i.getItemId())
                                                            .setCount(i.getCount())
                                                            .build())
                                    .toList(),
                            Retcode.RET_SUCC_VALUE));
            player.sendPacket(new PacketCompoundDataNotify(unlocked, getCompoundQueueData()));
        } else {
            player.sendPacket(
                    new PackageTakeCompoundOutputRsp(List.of(), Retcode.RET_COMPOUND_NOT_FINISH_VALUE));
        }
    }

    public void onPlayerLogin() {
        player.sendPacket(new PacketCompoundDataNotify(unlocked, getCompoundQueueData()));
    }
}
