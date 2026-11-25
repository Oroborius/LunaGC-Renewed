package emu.grasscutter.game.quest.exec;

import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.*;
import emu.grasscutter.game.quest.enums.QuestExec;
import emu.grasscutter.game.quest.handlers.QuestExecHandler;
import java.util.LinkedHashSet;

/** Locks waypoints again (the permanent unlock comes back with the next unlock). */
@QuestValueExec(QuestExec.QUEST_EXEC_LOCK_POINT)
public class ExecLockPoint extends QuestExecHandler {
    @Override
    public boolean execute(GameQuest quest, QuestData.QuestExecParam condition, String... paramStr) {
        var pointIds = parsePoints(paramStr);
        if (pointIds == null) return false;
        int sceneId = Integer.parseInt(paramStr[0].trim());
        var manager = quest.getOwner().getProgressManager();
        for (int pointId : pointIds) manager.lockTransPoint(sceneId, pointId);
        return true;
    }

    /** Params: scene id, then one point id or a comma separated list. */
    static LinkedHashSet<Integer> parsePoints(String... paramStr) {
        if (paramStr == null || paramStr.length < 2) return null;
        var pointIds = new LinkedHashSet<Integer>();
        try {
            if (Integer.parseInt(paramStr[0].trim()) <= 0) return null;
            for (var value : paramStr[1].split(",")) {
                if (value.isBlank()) continue;
                int pointId = Integer.parseInt(value.trim());
                if (pointId <= 0) return null;
                pointIds.add(pointId);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return pointIds.isEmpty() ? null : pointIds;
    }
}
