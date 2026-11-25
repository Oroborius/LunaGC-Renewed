package emu.grasscutter.game.quest.exec;

import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.*;
import emu.grasscutter.game.quest.enums.QuestExec;
import emu.grasscutter.game.quest.handlers.QuestExecHandler;
import java.util.LinkedHashSet;

/** Shows points on the map again. */
@QuestValueExec(QuestExec.QUEST_EXEC_UNHIDE_SCENE_POINT)
public class ExecUnhideScenePoint extends QuestExecHandler {
    @Override
    public boolean execute(GameQuest quest, QuestData.QuestExecParam condition, String... paramStr) {
        var pointIds = ExecLockPoint.parsePoints(paramStr);
        if (pointIds == null) return false;
        int sceneId = Integer.parseInt(paramStr[0].trim());
        var manager = quest.getOwner().getProgressManager();
        return manager.setTransPointVisibility(sceneId, pointIds, true);
    }

}
