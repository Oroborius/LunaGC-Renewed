package emu.grasscutter.game.quest.exec;

import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.*;
import emu.grasscutter.game.quest.enums.QuestExec;
import emu.grasscutter.game.quest.handlers.QuestExecHandler;
import java.util.LinkedHashSet;

/** Hides points on the map. */
@QuestValueExec(QuestExec.QUEST_EXEC_HIDE_SCENE_POINT)
public class ExecHideScenePoint extends QuestExecHandler {
    @Override
    public boolean execute(GameQuest quest, QuestData.QuestExecParam condition, String... paramStr) {
        var pointIds = ExecLockPoint.parsePoints(paramStr);
        if (pointIds == null) return false;
        int sceneId = Integer.parseInt(paramStr[0].trim());
        var manager = quest.getOwner().getProgressManager();
        return manager.setTransPointVisibility(sceneId, pointIds, false);
    }

}
