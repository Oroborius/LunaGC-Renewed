package emu.grasscutter.game.achievement;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.achievement.AchievementData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.WatcherTriggerType;
import emu.grasscutter.server.packet.send.PacketWatcherAllDataNotify;
import java.util.ArrayList;
import java.util.List;

/**
 * Achievement watchers tracked by the client.
 *
 * <p>Many achievement triggers only happen on the client (blowing dandelion seeds with Anemo,
 * gliding feats, combat feats). At login the server lists every unfinished achievement as a
 * watcher; the client then reports progress for the ones it tracks with WatcherEvent*Notify.
 */
public final class AchievementWatchers {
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
        player.sendPacket(new PacketWatcherAllDataNotify(unfinishedIds(player.getAchievements())));
    }

    /** One watcher (an achievement id) progressed. */
    public static void onWatcherEvent(Player player, int watcherId, int addProgress) {
        if (player == null) return;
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
        var achievements = player.getAchievements();
        if (achievements == null) return;

        for (AchievementData data : GameData.getAchievementDataMap().values()) {
            if (data == null || !data.isUsed() || data.getTriggerConfig() == null) continue;
            if (data.getTriggerConfig().getTriggerType() != type) continue;
            if (achievements.isFinished(data.getId())) continue;
            if (!paramsMatch(data.getTriggerConfig().getParamList(), params)) continue;
            achievements.addProgress(data.getId(), Math.max(1, addProgress));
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
