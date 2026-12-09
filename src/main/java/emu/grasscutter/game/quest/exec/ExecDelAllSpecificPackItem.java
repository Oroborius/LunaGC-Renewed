package emu.grasscutter.game.quest.exec;

import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.*;
import emu.grasscutter.game.quest.enums.QuestExec;
import emu.grasscutter.game.quest.handlers.QuestExecHandler;

/** Takes every copy of one item from the bag. */
@QuestValueExec(QuestExec.QUEST_EXEC_DEL_ALL_SPECIFIC_PACK_ITEM)
public class ExecDelAllSpecificPackItem extends QuestExecHandler {
    @Override
    public boolean execute(GameQuest quest, QuestData.QuestExecParam condition, String... paramStr) {
        int itemId = Integer.parseInt(paramStr[0]);
        var inventory = quest.getOwner().getInventory();
        int count = inventory.getItemCountById(itemId);
        return count <= 0 || inventory.removeItemById(itemId, count);
    }
}
