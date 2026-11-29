package emu.grasscutter.game.entity.gadget.chest;

import emu.grasscutter.game.entity.gadget.GadgetChest;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.world.ChestReward;
import emu.grasscutter.server.event.player.PlayerOpenChestEvent;
import java.util.Random;

public class NormalChestInteractHandler implements ChestInteractHandler {
    private final ChestReward chestReward;

    public NormalChestInteractHandler(ChestReward rewardData) {
        this.chestReward = rewardData;
    }

    @Override
    public boolean isTwoStep() {
        return false;
    }

    @Override
    public boolean onInteract(GadgetChest chest, Player player) {
        // Invoke open chest event.
        var event = new PlayerOpenChestEvent(player, chest, this.chestReward);
        event.call();
        if (event.isCanceled()) return true;

        player.earnExp(chestReward.getAdvExp());
        player.getInventory().addItem(201, chestReward.getResin());

        var mora = chestReward.getMora() * (1 + (player.getWorldLevel() - 1) * 0.5);
        player.getInventory().addItem(202, (int) mora);

        for (int i = 0; i < chestReward.getContent().size(); i++) {
            var item = chestReward.getContent().get(i);
            if (!isChestItem(item.getItemId())) continue;
            chest.getGadget().getScene().addItemEntity(item.getItemId(), item.getCount(), chest.getGadget());
        }

        var random = new Random(System.currentTimeMillis());
        var randomPool =
                chestReward.getRandomContent().stream().filter(item -> isChestItem(item.getItemId())).toList();
        for (int i = 0; i < chestReward.getRandomCount() && !randomPool.isEmpty(); i++) {
            var item = randomPool.get(random.nextInt(randomPool.size()));
            chest
                    .getGadget()
                    .getScene()
                    .addItemEntity(item.getItemId(), item.getCount(), chest.getGadget());
        }

        return true;
    }

    /**
     * The fallback reward table predates the real chest drops and lists wish items and 5-star gear.
     * Official chests never drop either, so the fallback leaves them out.
     */
    private static boolean isChestItem(int itemId) {
        if (itemId == 223 || itemId == 224) return false; // Intertwined / Acquaint Fate
        var data = emu.grasscutter.data.GameData.getItemDataMap().get(itemId);
        return data == null || data.getRankLevel() < 5;
    }
}
