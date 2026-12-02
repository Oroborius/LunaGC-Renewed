package emu.grasscutter.game.achievement;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.achievement.AchievementData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.player.ProgressTriggers;
import emu.grasscutter.game.props.WatcherTriggerType;
import emu.grasscutter.game.quest.enums.ParentQuestState;
import emu.grasscutter.game.quest.enums.QuestState;
import java.util.*;

/** Achievements whose triggers happen on the server (chests, quests, map unlocks, statues). */
public final class AchievementTriggers {
    private static final int TEYVAT_SCENE = 3;

    private static final Set<WatcherTriggerType> STATE_TYPES =
            EnumSet.of(
                    WatcherTriggerType.TRIGGER_FINISH_QUEST_AND,
                    WatcherTriggerType.TRIGGER_FINISH_QUEST_OR,
                    WatcherTriggerType.TRIGGER_FINISH_PARENT_QUEST_AND,
                    WatcherTriggerType.TRIGGER_FINISH_PARENT_QUEST_OR,
                    WatcherTriggerType.TRIGGER_UNLOCK_AREA,
                    WatcherTriggerType.TRIGGER_UNLOCK_TRANS_POINT,
                    WatcherTriggerType.TRIGGER_CITY_LEVEL_UP,
                    WatcherTriggerType.TRIGGER_AVATAR_PROMOTE,
                    WatcherTriggerType.TRIGGER_WEAPON_PROMOTE,
                    WatcherTriggerType.TRIGGER_QUEST_GLOBAL_VAR_EQUAL);

    private static volatile Map<WatcherTriggerType, List<AchievementData>> byType;

    private AchievementTriggers() {}

    private static Map<WatcherTriggerType, List<AchievementData>> index() {
        var map = byType;
        if (map != null) return map;
        synchronized (AchievementTriggers.class) {
            if (byType != null) return byType;
            var built = new EnumMap<WatcherTriggerType, List<AchievementData>>(WatcherTriggerType.class);
            for (var data : GameData.getAchievementDataMap().values()) {
                if (data == null || !data.isUsed() || data.getTriggerConfig() == null) continue;
                var type = data.getTriggerConfig().getTriggerType();
                if (type == null || type == WatcherTriggerType.TRIGGER_NONE) continue;
                built.computeIfAbsent(type, t -> new ArrayList<>()).add(data);
            }
            byType = built;
            return built;
        }
    }

    /** Counted events: chests opened. */
    public static void onEvent(Player player, WatcherTriggerType type, int param, int count, int areaId) {
        var achievements = player.getAchievements();
        if (achievements == null) return;
        var list = index().get(type);
        if (list == null) return;

        switch (type) {
            case TRIGGER_OPEN_CHEST_WITH_GADGET_ID, TRIGGER_OPEN_WORLD_CHEST -> {
                for (var data : list) {
                    if (achievements.isFinished(data.getId())) continue;
                    var params = data.getTriggerConfig().getParamList();
                    if (!listContains(param(params, 0), param, true)) continue;
                    if (!listContains(param(params, 2), areaId, true)) continue;
                    achievements.addProgress(data.getId(), count);
                }
            }
            case TRIGGER_GADGET_INTERACTABLE -> {
                for (var data : list) {
                    if (achievements.isFinished(data.getId())) continue;
                    if (!listContains(param(data.getTriggerConfig().getParamList(), 0), param, false)) continue;
                    achievements.addProgress(data.getId(), count);
                }
            }
            default -> {}
        }
    }

    /** Items received: "obtain N of item X" achievements. */
    public static void onItemObtained(Player player, int itemId, int count) {
        var achievements = player.getAchievements();
        if (achievements == null || count <= 0) return;
        for (var type : List.of(WatcherTriggerType.TRIGGER_OBTAIN_MATERIAL_NUM, WatcherTriggerType.TRIGGER_OBTAIN_ITEM_NUM)) {
            var list = index().get(type);
            if (list == null) continue;
            for (var data : list) {
                if (achievements.isFinished(data.getId())) continue;
                if (!listContains(param(data.getTriggerConfig().getParamList(), 0), itemId, false)) continue;
                achievements.addProgress(data.getId(), count);
            }
        }
    }

    /** A scene script marked a player action ("action, stage, value"). */
    public static void onPlayerAction(Player player, int action, int stage, int value, int sceneId) {
        var achievements = player.getAchievements();
        if (achievements == null) return;
        var list = index().get(WatcherTriggerType.TRIGGER_GROUP_NOTIFY);
        if (list == null) return;
        var marked = List.of(action, stage, value);
        int areaId = -1;
        for (var data : list) {
            if (achievements.isFinished(data.getId())) continue;
            var params = data.getTriggerConfig().getParamList();
            if (!marked.equals(ids(param(params, 0)))) continue;
            // Region goals (e.g. Seelies of one region) only count where the player is.
            var region = param(params, 1);
            var areas = param(params, 2);
            if (!region.isEmpty() || !areas.isEmpty()) {
                if (areaId < 0) areaId = ProgressTriggers.areaIdAt(sceneId, player.getPosition());
                if (!areas.isEmpty() && !listContains(areas, areaId, false)) continue;
                if (areas.isEmpty() && !region.isEmpty()) {
                    var city = GameData.getCityDataMap().get(parse(region));
                    if (city == null || city.getAreaIdVec() == null || !city.getAreaIdVec().contains(areaId)) continue;
                }
            }
            achievements.addProgress(data.getId(), 1);
        }
    }

    /** Goals that follow the player's state: re-evaluated on login and whenever it changes. */
    public static void refresh(Player player) {
        var achievements = player.getAchievements();
        if (achievements == null) return;
        var index = index();
        for (var type : STATE_TYPES) {
            var list = index.get(type);
            if (list == null) continue;
            for (var data : list) {
                if (achievements.isFinished(data.getId())) continue;
                int value = stateValue(player, type, data);
                if (value > 0) achievements.raiseProgress(data.getId(), value);
            }
        }
    }

    private static int stateValue(Player player, WatcherTriggerType type, AchievementData data) {
        var params = data.getTriggerConfig().getParamList();
        int total = Math.max(1, data.getProgress());
        var quests = player.getQuestManager();
        return switch (type) {
            case TRIGGER_FINISH_QUEST_AND -> all(ids(param(params, 0)), id -> isQuestFinished(player, id)) ? total : 0;
            case TRIGGER_FINISH_QUEST_OR -> any(ids(param(params, 0)), id -> isQuestFinished(player, id)) ? total : 0;
            case TRIGGER_FINISH_PARENT_QUEST_AND -> all(ids(param(params, 0)), id -> isParentFinished(player, id)) ? total : 0;
            case TRIGGER_FINISH_PARENT_QUEST_OR -> any(ids(param(params, 0)), id -> isParentFinished(player, id)) ? total : 0;
            case TRIGGER_UNLOCK_AREA -> all(ids(param(params, 0)), id -> isAreaUnlocked(player, id)) ? total : 0;
            case TRIGGER_UNLOCK_TRANS_POINT -> countWaypoints(player, ids(param(params, 2)));
            case TRIGGER_AVATAR_PROMOTE -> player.getAvatars().getAvatars().values().stream()
                    .anyMatch(a -> a.getPromoteLevel() >= parse(param(params, 0))) ? total : 0;
            case TRIGGER_WEAPON_PROMOTE -> java.util.stream.StreamSupport.stream(player.getInventory().spliterator(), false)
                    .anyMatch(item -> item.getItemType() == emu.grasscutter.game.inventory.ItemType.ITEM_WEAPON
                            && item.getPromoteLevel() >= parse(param(params, 0))) ? total : 0;
            case TRIGGER_QUEST_GLOBAL_VAR_EQUAL -> {
                Integer value = quests.getQuestGlobalVarValue(parse(param(params, 0)));
                yield value != null && value == parse(param(params, 1)) ? total : 0;
            }
            case TRIGGER_CITY_LEVEL_UP -> {
                var city = player.getCityInfoData() == null ? null : player.getCityInfoData().get(parse(param(params, 0)));
                yield city != null && city.getLevel() >= parse(param(params, 1)) ? total : 0;
            }
            default -> 0;
        };
    }

    private static boolean isQuestFinished(Player player, int questId) {
        var quest = player.getQuestManager().getQuestById(questId);
        return quest != null && quest.getState() == QuestState.QUEST_STATE_FINISHED;
    }

    private static boolean isParentFinished(Player player, int mainQuestId) {
        var quest = player.getQuestManager().getMainQuestById(mainQuestId);
        return quest != null && quest.getState() == ParentQuestState.PARENT_QUEST_STATE_FINISHED;
    }

    private static boolean isAreaUnlocked(Player player, int areaId) {
        return player.getUnlockedSceneAreas(TEYVAT_SCENE).contains(areaId);
    }

    private static int countWaypoints(Player player, List<Integer> areas) {
        if (areas.isEmpty()) return 0;
        int count = 0;
        for (int pointId : player.getUnlockedScenePoints(TEYVAT_SCENE)) {
            var entry = GameData.getScenePointEntryById(TEYVAT_SCENE, pointId);
            if (entry == null || entry.getPointData() == null) continue;
            var point = entry.getPointData();
            if (!areas.contains(point.getAreaId())) continue;
            if (ProgressTriggers.isTeleportWaypoint(point)) count++;
        }
        return count;
    }

    private static String param(String[] params, int index) {
        return params == null || index >= params.length || params[index] == null ? "" : params[index].trim();
    }

    private static int parse(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static List<Integer> ids(String list) {
        var out = new ArrayList<Integer>();
        if (list == null || list.isBlank()) return out;
        for (var part : list.split("[;,]")) {
            if (part.isBlank()) continue;
            try {
                out.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    /** True when the list contains the value; an empty list matches anything when allowed. */
    static boolean listContains(String list, int value, boolean emptyMatches) {
        var ids = ids(list);
        if (ids.isEmpty()) return emptyMatches;
        return ids.contains(value);
    }

    private static boolean all(List<Integer> ids, java.util.function.IntPredicate test) {
        return !ids.isEmpty() && ids.stream().allMatch(test::test);
    }

    private static boolean any(List<Integer> ids, java.util.function.IntPredicate test) {
        return ids.stream().anyMatch(test::test);
    }
}
