package emu.grasscutter.game.quest.exec;

import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.GameQuest;
import emu.grasscutter.game.quest.QuestValueExec;
import emu.grasscutter.game.quest.enums.QuestExec;
import emu.grasscutter.game.quest.handlers.QuestExecHandler;
import java.util.Arrays;

@QuestValueExec(QuestExec.QUEST_EXEC_BATCH_SET_OPEN_STATE)
public final class ExecBatchSetOpenState extends QuestExecHandler {
    @Override
    public boolean execute(GameQuest quest, QuestData.QuestExecParam condition, String... params) {
        if (params.length != 2) {
            return false;
        }

        int[] stateIds;
        int[] values;
        try {
            stateIds = Arrays.stream(params[0].split(",", -1)).map(String::trim)
                    .mapToInt(Integer::parseInt).toArray();
            values = Arrays.stream(params[1].split(",", -1)).map(String::trim)
                    .mapToInt(Integer::parseInt).toArray();
        } catch (NumberFormatException e) {
            return false;
        }
        if (stateIds.length != values.length) {
            return false;
        }

        var progress = quest.getOwner().getProgressManager();
        for (int i = 0; i < stateIds.length; i++) {
            progress.forceSetOpenState(stateIds[i], values[i]);
        }
        return true;
    }
}
