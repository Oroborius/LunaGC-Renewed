package emu.grasscutter.game.managers.deforestation;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.player.*;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.net.proto.*;
import java.util.*;

public class DeforestationManager extends BasePlayerManager {
    private static final double MAX_HARVEST_DISTANCE = 8;
    static final int RECORD_EXPIRED_SECONDS = 60 * 5; // 5 min
    static final int RECORD_MAX_TIMES = 3; // max number of wood
    static final int RECORD_MAX_TIMES_OTHER_HIT_TREE = 10; // if hit 10 times other trees, reset wood
    private static final HashMap<Integer, Integer> ColliderTypeToWoodItemID = new HashMap<>();

    static {
        /* define wood types which reflected to item id*/
        ColliderTypeToWoodItemID.put(1, 101301);
        ColliderTypeToWoodItemID.put(2, 101302);
        ColliderTypeToWoodItemID.put(3, 101303);
        ColliderTypeToWoodItemID.put(4, 101304);
        ColliderTypeToWoodItemID.put(5, 101305);
        ColliderTypeToWoodItemID.put(6, 101306);
        ColliderTypeToWoodItemID.put(7, 101307);
        ColliderTypeToWoodItemID.put(8, 101308);
        ColliderTypeToWoodItemID.put(9, 101309);
        ColliderTypeToWoodItemID.put(10, 101310);
        ColliderTypeToWoodItemID.put(11, 101311);
        ColliderTypeToWoodItemID.put(12, 101312);
        ColliderTypeToWoodItemID.put(13, 101313);
        ColliderTypeToWoodItemID.put(14, 101314);
        ColliderTypeToWoodItemID.put(15, 101315);
        ColliderTypeToWoodItemID.put(16, 101316);
        ColliderTypeToWoodItemID.put(17, 101317);
    }

    private final ArrayList<HitTreeRecord> currentRecord;

    public DeforestationManager(Player player) {
        super(player);
        this.currentRecord = new ArrayList<>();
    }

    public void resetWood() {
        synchronized (currentRecord) {
            currentRecord.clear();
        }
    }

    public void onDeforestationInvoke(HitTreeNotifyOuterClass.HitTreeNotify hit) {
        if (player.getScene() == null || !hit.hasTreePos()) {
            return;
        }

        var tree = hit.getTreePos();
        var position = new Position(tree.getX(), tree.getY(), tree.getZ());
        if (!(player.getPosition().computeDistance(position) <= MAX_HARVEST_DISTANCE)) {
            return;
        }

        Integer itemId = ColliderTypeToWoodItemID.get(hit.getTreeType());
        if (itemId == null) {
            Grasscutter.getLogger().warn("No wood type {} found.", hit.getTreeType());
            return;
        }

        synchronized (currentRecord) {
            int positionHash = tree.hashCode();
            HitTreeRecord record = searchRecord(positionHash);
            if (record == null) {
                record = new HitTreeRecord(positionHash);
            } else {
                currentRecord.remove(record);
            }
            currentRecord.add(record);
            if (currentRecord.size() > RECORD_MAX_TIMES_OTHER_HIT_TREE) {
                currentRecord.remove(0);
            }

            long now = System.currentTimeMillis();
            if (record.canHarvest(now)
                    && player.getInventory().addItem(itemId, 1, ActionReason.HitTreeDrop)) {
                record.harvest(now);
            }
        }
    }

    private HitTreeRecord searchRecord(int id) {
        for (HitTreeRecord record : currentRecord) {
            if (record.getUnique() == id) {
                return record;
            }
        }
        return null;
    }
}
