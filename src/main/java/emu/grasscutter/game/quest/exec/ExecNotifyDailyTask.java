package emu.grasscutter.game.quest.exec;

import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.*;
import emu.grasscutter.game.quest.enums.QuestExec;
import emu.grasscutter.game.quest.handlers.QuestExecHandler;
import emu.grasscutter.server.packet.send.PacketDailyTaskProgressNotify;

/** A commission quest step refreshes the commission's progress on the client. */
@QuestValueExec(QuestExec.QUEST_EXEC_NOTIFY_DAILY_TASK)
public class ExecNotifyDailyTask extends QuestExecHandler {
    @Override
    public boolean execute(GameQuest quest, QuestData.QuestExecParam condition, String... paramStr) {
        if (paramStr == null || paramStr.length < 1) return false;
        final int taskId;
        try {
            taskId = Integer.parseInt(paramStr[0].trim());
        } catch (NumberFormatException ignored) {
            return false;
        }
        var player = quest.getOwner();
        var manager = player.getDailyTaskManager();
        var task = manager == null ? null : manager.getDailyTask(taskId);
        if (task == null) return false;
        // Only report the current progress; the commission is completed by its own conditions.
        player.sendPacket(new PacketDailyTaskProgressNotify(task));
        return true;
    }
}
