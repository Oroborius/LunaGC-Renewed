package emu.grasscutter.game.quest.exec;

import emu.grasscutter.data.excels.quest.QuestData.QuestExecParam;
import emu.grasscutter.game.quest.*;
import emu.grasscutter.game.quest.enums.QuestExec;
import emu.grasscutter.game.quest.handlers.QuestExecHandler;

@QuestValueExec(QuestExec.QUEST_EXEC_UNLOCK_AVATAR_TEAM)
public final class ExecUnlockAvatarTeam extends QuestExecHandler {
    @Override
    public boolean execute(GameQuest quest, QuestExecParam condition, String... paramStr) {
        var owner = quest.getOwner();
        if (owner == null || owner.getTeamManager() == null) return false;
        // Unlocking a team that was never locked (e.g. after a relog) is fine.
        owner.getTeamManager().unlockQuestTeam();
        return true;
    }
}
