package emu.grasscutter.game.player;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.ScenePointEntry;
import emu.grasscutter.game.achievement.AchievementTriggers;
import emu.grasscutter.game.props.EntityType;
import emu.grasscutter.game.props.WatcherTriggerType;
import emu.grasscutter.game.world.Position;

/**
 * Feeds gameplay events into the systems that track them on the server: achievements and the
 * Adventurer Handbook investigations.
 */
public final class ProgressTriggers {
    private ProgressTriggers() {}

    /** Something happened {@code count} times; {@code param} is its subject (gadget, monster, ...). */
    public static void onEvent(Player player, WatcherTriggerType type, int param, int count, int areaId) {
        if (player == null || type == null || count <= 0) return;
        try {
            AchievementTriggers.onEvent(player, type, param, count, areaId);
            if (player.getInvestigationManager() != null) {
                player.getInvestigationManager().onEvent(type, param, count, areaId);
            }
        } catch (RuntimeException e) {
            Grasscutter.getLogger().warn("Progress trigger {} failed for {}", type, player.getUid(), e);
        }
    }

    /** Re-evaluates the goals that depend on the player's state (quests, unlocks, levels, gear). */
    public static void onStateChanged(Player player) {
        if (player == null) return;
        try {
            AchievementTriggers.refresh(player);
            if (player.getInvestigationManager() != null) {
                player.getInvestigationManager().refresh();
            }
        } catch (RuntimeException e) {
            Grasscutter.getLogger().warn("Progress refresh failed for {}", player.getUid(), e);
        }
    }

    /** A world chest was opened. */
    public static void onChestOpened(Player player, int gadgetId, int sceneId, Position pos) {
        int areaId = areaIdAt(sceneId, pos);
        onEvent(player, WatcherTriggerType.TRIGGER_OPEN_CHEST_WITH_GADGET_ID, gadgetId, 1, areaId);
        onEvent(player, WatcherTriggerType.TRIGGER_OPEN_WORLD_CHEST, gadgetId, 1, areaId);
    }

    /** The region (level 1 area) a position belongs to: the area of the closest map point. */
    public static int areaIdAt(int sceneId, Position pos) {
        if (pos == null) return 0;
        ScenePointEntry best = null;
        double bestDist = Double.MAX_VALUE;
        for (var entry : GameData.getScenePointsPerScene().getOrDefault(sceneId, java.util.List.of())) {
            var point = GameData.getScenePointEntryById(sceneId, entry);
            if (point == null || point.getPointData() == null || point.getPointData().getAreaId() <= 0) continue;
            var p = point.getPointData().getPos();
            if (p == null) continue;
            double dx = p.getX() - pos.getX();
            double dz = p.getZ() - pos.getZ();
            double d = dx * dx + dz * dz;
            if (d < bestDist) {
                bestDist = d;
                best = point;
            }
        }
        return best == null ? 0 : best.getPointData().getAreaId();
    }

    /** Waypoints, the Statues of The Seven excluded. */
    public static boolean isTeleportWaypoint(emu.grasscutter.data.common.PointData point) {
        if ("SceneTransPoint".equals(point.getType())) {
            return true;
        }
        var gadget = GameData.getGadgetDataMap().get(point.getGadgetId());
        return gadget != null && gadget.getType() == EntityType.TransPointSecond;
    }
}
