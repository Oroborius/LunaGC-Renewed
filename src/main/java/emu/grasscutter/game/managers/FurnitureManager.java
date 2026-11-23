package emu.grasscutter.game.managers;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.FurnitureMakeConfigData;
import emu.grasscutter.game.home.FurnitureMakeSlotItem;
import emu.grasscutter.game.player.*;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.net.proto.FurnitureClaimOuterClass.FurnitureClaim;
import emu.grasscutter.net.proto.FurnitureMakeDataOuterClass.FurnitureMakeData;
import emu.grasscutter.net.proto.ItemParamOuterClass.ItemParam;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.packet.send.*;
import emu.grasscutter.utils.Utils;
import java.util.*;

public class FurnitureManager extends BasePlayerManager {

    public FurnitureManager(Player player) {
        super(player);
    }

    public void onLogin() {
        notifyUnlockFurniture();
        notifyUnlockFurnitureSuite();
    }

    public void notifyUnlockFurniture() {
        player
                .getSession()
                .send(new PacketUnlockedFurnitureFormulaDataNotify(player.getUnlockedFurniture()));
    }

    public void notifyUnlockFurnitureSuite() {
        player
                .getSession()
                .send(new PacketUnlockedFurnitureSuiteDataNotify(player.getUnlockedFurnitureSuite()));
    }

    public boolean unlockFurnitureFormula(int id) {
        if (!player.getUnlockedFurniture().add(id)) {
            return false; // Already unlocked!
        }
        notifyUnlockFurniture();
        return true;
    }

    public boolean unlockFurnitureSuite(int id) {
        if (!player.getUnlockedFurnitureSuite().add(id)) {
            return false; // Already unlocked!
        }
        notifyUnlockFurnitureSuite();
        return true;
    }

    public synchronized void startMake(int makeId, int avatarId) {
        var makeData = GameData.getFurnitureMakeConfigDataMap().get(makeId);
        if (makeData == null) {
            player
                    .getSession()
                    .send(
                            new PacketFurnitureMakeStartRsp(Retcode.RET_FURNITURE_MAKE_CONFIG_ERROR_VALUE, null));
            return;
        }

        // check slot count
        if (player.getHome().getLevelData().getFurnitureMakeSlotCount()
                <= player.getHome().getFurnitureMakeSlotItemList().size()) {
            player
                    .getSession()
                    .send(new PacketFurnitureMakeStartRsp(Retcode.RET_FURNITURE_MAKE_SLOT_FULL_VALUE, null));
            return;
        }

        // pay items first
        if (!player.getInventory().payItems(makeData.getMaterialItems())) {
            player
                    .getSession()
                    .send(
                            new PacketFurnitureMakeStartRsp(
                                    Retcode.RET_HOME_FURNITURE_COUNT_NOT_ENOUGH_VALUE, null));
            return;
        }

        var queue = player.getHome().getFurnitureMakeSlotItemList();
        int index = 0;
        var usedSlots = new HashSet<Integer>();
        queue.forEach(slot -> usedSlots.add(slot.getIndex()));
        while (usedSlots.contains(index)) {
            index++;
        }

        var furnitureSlot =
                FurnitureMakeSlotItem.of()
                        .index(index)
                        .avatarId(avatarId)
                        .makeId(makeId)
                        .beginTime(Utils.getCurrentSeconds())
                        .durTime(makeData.getMakeTime())
                        .build();

        // add furniture make task
        player.getHome().getFurnitureMakeSlotItemList().add(furnitureSlot);
        player
                .getSession()
                .send(
                        new PacketFurnitureMakeStartRsp(
                                Retcode.RET_SUCC_VALUE,
                                player.getHome().getFurnitureMakeSlotItemList().stream()
                                        .map(FurnitureMakeSlotItem::toProto)
                                        .toList()));

        player.getHome().save();
    }

    public void queryStatus() {
        if (player.getHome().getFurnitureMakeSlotItemList() == null) {
            player.getHome().setFurnitureMakeSlotItemList(new ArrayList<>());
        }

        player.sendPacket(new PacketFurnitureMakeRsp(player.getHome()));
    }

    public void take(int index, int makeId, boolean isFastFinish) {
        var result = claim(List.of(FurnitureClaim.newBuilder().setIndex(index)
                .setMakeId(makeId).setIsFastFinish(isFastFinish).build()));
        player.sendPacket(new PacketTakeFurnitureMakeRsp(result.retcode(), makeId, result.output(), result.queue()));
    }

    public record ClaimResult(int retcode, List<ItemParam> output, List<FurnitureMakeData> queue) {}

    private record CompletedCraft(FurnitureMakeSlotItem slot, FurnitureMakeConfigData recipe) {}

    public synchronized ClaimResult claim(List<FurnitureClaim> claims) {
        var home = player.getHome();
        var queue = home.getFurnitureMakeSlotItemList();
        var completed = new ArrayList<CompletedCraft>();
        var usedSlots = new HashSet<Integer>();
        int vials = 0;
        int now = Utils.getCurrentSeconds();

        for (var claim : claims) {
            var recipe = GameData.getFurnitureMakeConfigDataMap().get(claim.getMakeId());
            if (recipe == null) {
                return claimError(Retcode.RET_FURNITURE_MAKE_CONFIG_ERROR);
            }
            var slot = queue.stream()
                    .filter(entry -> entry.getIndex() == claim.getIndex() && entry.getMakeId() == claim.getMakeId())
                    .findFirst().orElse(null);
            if (slot == null || !usedSlots.add(claim.getIndex())) {
                return claimError(Retcode.RET_FURNITURE_MAKE_NO_MAKE_DATA);
            }
            if (now < (long) slot.getBeginTime() + slot.getDurTime()) {
                if (!claim.getIsFastFinish()) {
                    return claimError(Retcode.RET_FURNITURE_MAKE_UNFINISH);
                }
                vials += Math.max(1, recipe.getQuickFetchMaterialNum());
            }
            completed.add(new CompletedCraft(slot, recipe));
        }

        if (vials > 0 && !player.getInventory().payItem(107013, vials)) {
            return claimError(Retcode.RET_FURNITURE_MAKE_UNFINISH);
        }

        var output = new ArrayList<ItemParam>();
        for (var craft : completed) {
            var recipe = craft.recipe();
            player.getInventory().addItem(recipe.getFurnitureItemID(), recipe.getCount());
            queue.remove(craft.slot());
            if (home.furnitureShouldGiveExp(recipe.getFurnitureItemID())) {
                player.getInventory().addItem(121, recipe.getExp(), ActionReason.FurnitureMakeTake);
            }
            output.add(ItemParam.newBuilder().setItemId(recipe.getFurnitureItemID()).setCount(recipe.getCount()).build());
        }
        home.save();
        return new ClaimResult(Retcode.RET_SUCC_VALUE, output, queue.stream().map(FurnitureMakeSlotItem::toProto).toList());
    }

    private ClaimResult claimError(Retcode retcode) {
        return new ClaimResult(retcode.getNumber(), List.of(),
                player.getHome().getFurnitureMakeSlotItemList().stream().map(FurnitureMakeSlotItem::toProto).toList());
    }
}
