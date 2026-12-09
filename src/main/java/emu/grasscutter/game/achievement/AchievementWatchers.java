package emu.grasscutter.game.achievement;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.achievement.AchievementData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.WatcherTriggerType;
import emu.grasscutter.server.packet.send.PacketWatcherAllDataNotify;
import java.util.ArrayList;
import java.util.List;

// Adapted from AstaPS (MeChen618/AstaPS, GPL-3.0), commit ab8b7327
/**
 * Achievement watchers tracked by the client.
 *
 * <p>Many achievement triggers only happen on the client (blowing dandelion seeds with Anemo,
 * gliding feats, combat feats). At login the server lists every unfinished achievement as a
 * watcher; the client then reports progress for the ones it tracks with WatcherEvent*Notify.
 */
public final class AchievementWatchers {
    /** Achievements that keep the best single value (a record), not a running total. */
    private static final java.util.Set<WatcherTriggerType> BEST_VALUE_TYPES =
            java.util.EnumSet.of(
                    WatcherTriggerType.TRIGGER_MAX_CRITICAL_DAMAGE,
                    WatcherTriggerType.TRIGGER_MAX_DASH_TIME,
                    WatcherTriggerType.TRIGGER_MAX_FLY_TIME,
                    WatcherTriggerType.TRIGGER_MAX_FLY_MAP_DISTANCE);

    private AchievementWatchers() {}

    /** Watcher ids for every achievement the player has not finished yet. */
    public static List<Integer> unfinishedIds(Achievements achievements) {
        var ids = new ArrayList<Integer>();
        for (AchievementData data : GameData.getAchievementDataMap().values()) {
            if (data == null || !data.isUsed()) continue;
            if (!achievements.isFinished(data.getId())) ids.add(data.getId());
        }
        ids.sort(Integer::compareTo);
        return ids;
    }

    public static void sendAll(Player player) {
        // Push tips watchers ride along: the client only reports triggers it was told to watch.
        var ids = new java.util.LinkedHashSet<Integer>(unfinishedIds(player.getAchievements()));
        ids.addAll(emu.grasscutter.game.player.PushTipsManager.of(player).pendingWatcherIds());
        player.sendPacket(new PacketWatcherAllDataNotify(new ArrayList<>(ids)));
    }

    /** A tip was recorded: send the list again so the client stops watching for it. */
    private static void stopWatching(Player player) {
        if (player.getAchievements() != null) sendAll(player);
    }

    /** One watcher (an achievement id) progressed. */
    public static void onWatcherEvent(Player player, int watcherId, int addProgress) {
        if (player == null) return;
        if (emu.grasscutter.game.player.PushTipsManager.of(player).onWatcherEvent(watcherId) > 0) {
            stopWatching(player);
        }
        var achievements = player.getAchievements();
        if (achievements == null || achievements.isInvalid(watcherId)) {
            Grasscutter.getLogger()
                    .debug("[Watcher] uid={} event for unknown watcher {}", player.getUid(), watcherId);
            return;
        }
        achievements.addProgress(watcherId, Math.max(1, addProgress));
    }

    /** Every unfinished achievement of this trigger type whose parameters match progresses. */
    public static void onTypeEvent(Player player, int triggerType, List<Integer> params, int addProgress) {
        if (player == null) return;
        var type = WatcherTriggerType.getTypeByValue(triggerType);
        if (type == WatcherTriggerType.TRIGGER_NONE) {
            Grasscutter.getLogger()
                    .debug("[Watcher] uid={} unknown trigger type {} params={}", player.getUid(), triggerType, params);
            return;
        }
        if (emu.grasscutter.game.player.PushTipsManager.of(player).onTriggerEvent(type, params) > 0) {
            stopWatching(player);
        }
        var achievements = player.getAchievements();
        if (achievements == null) return;

        for (AchievementData data : GameData.getAchievementDataMap().values()) {
            if (data == null || !data.isUsed() || data.getTriggerConfig() == null) continue;
            if (data.getTriggerConfig().getTriggerType() != type) continue;
            if (achievements.isFinished(data.getId())) continue;
            if (!paramsMatch(data.getTriggerConfig().getParamList(), params)) continue;
            if (BEST_VALUE_TYPES.contains(type)) {
                // Adapted from AstaPS (MeChen618/AstaPS, GPL-3.0), commit d0304231 (triggerMax):
                // "highest X so far" achievements keep the best value instead of adding up hits.
                achievements.raiseProgress(data.getId(), addProgress);
            } else {
                achievements.addProgress(data.getId(), Math.max(1, addProgress));
            }
        }
    }

    /**
     * Excel params are strings; numeric ones must equal the reported param at the same index.
     * Non-numeric params (names, lists) cannot be reported as numbers and are not compared.
     */
    public static boolean paramsMatch(String[] excelParams, List<Integer> reported) {
        if (excelParams == null) return true;
        for (int i = 0; i < excelParams.length; i++) {
            var param = excelParams[i];
            if (param == null || param.isBlank()) continue;
            int value;
            try {
                value = Integer.parseInt(param.trim());
            } catch (NumberFormatException e) {
                continue;
            }
            if (i >= reported.size() || reported.get(i) != value) return false;
        }
        return true;
    }
}
