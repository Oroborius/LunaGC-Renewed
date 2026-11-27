package emu.grasscutter.game.quest.content;

import static emu.grasscutter.game.quest.enums.QuestContent.QUEST_CONTENT_LEAVE_SCENE_RANGE;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.*;
import emu.grasscutter.game.world.Position;
import java.util.regex.Pattern;

/**
 * Met once the player is in scene param[0] and farther than param[1] from the point given in the
 * condition. The point can be a named scene dummy point or an inline position.
 */
@QuestValueContent(QUEST_CONTENT_LEAVE_SCENE_RANGE)
public class ContentLeaveSceneRange extends BaseContent {
    private static final Pattern POINT =
            Pattern.compile("\\[(\\d+)_[^:]+:([^,]+),([^,]+),([^,\\]]+)(?:,[^\\]]*)?\\]");

    @Override
    public boolean execute(
            GameQuest quest, QuestData.QuestContentCondition condition, String paramStr, int... params) {
        var expected = condition.getParam();
        if (expected == null || expected.length < 2 || expected[1] < 0) return false;
        if (params.length > 0 && params[0] != expected[0]) return false;
        var player = quest.getOwner();
        var scene = player.getScene();
        if (scene == null || scene.getId() != expected[0]) return false;
        var center = resolvePoint(condition.getParamStr(), scene.getId());
        double distance = center == null ? -1 : player.getPosition().computeDistance(center);
        emu.grasscutter.Grasscutter.getLogger()
                .debug(
                        "LEAVE_SCENE_RANGE quest={} centre={} distance={} radius={}",
                        quest.getSubQuestId(),
                        center,
                        distance,
                        expected[1]);
        return center != null && distance > expected[1];
    }

    private static Position resolvePoint(String spec, int sceneId) {
        if (spec == null || spec.isBlank()) return null;
        spec = spec.trim();
        if (spec.startsWith("[")) return parsePoint(spec, sceneId);

        var globals = GameData.getScriptSceneDataMap().get("flat.luas.scenes.full_globals.lua.json");
        if (globals == null || globals.getScriptObjectList() == null) return null;
        var points = globals.getScriptObjectList().get(sceneId + "/scene" + sceneId + "_dummy_points.lua");
        if (points == null || points.getDummyPoints() == null) return null;
        var position = points.getDummyPoints().get(spec + ".pos");
        if (position == null || position.size() < 3) return null;
        var x = position.get(0);
        var y = position.get(1);
        var z = position.get(2);
        if (x == null || y == null || z == null) return null;
        return Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z)
                ? new Position(x, y, z)
                : null;
    }

    static Position parsePoint(String spec, int sceneId) {
        if (spec == null) return null;
        var match = POINT.matcher(spec.trim());
        if (!match.matches()) return null;
        try {
            if (Integer.parseInt(match.group(1)) != sceneId) return null;
            float x = Float.parseFloat(match.group(2));
            float y = Float.parseFloat(match.group(3));
            float z = Float.parseFloat(match.group(4));
            return Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z)
                    ? new Position(x, y, z)
                    : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
