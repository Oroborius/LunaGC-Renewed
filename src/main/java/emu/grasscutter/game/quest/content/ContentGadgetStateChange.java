package emu.grasscutter.game.quest.content;

import static emu.grasscutter.game.quest.enums.QuestContent.QUEST_CONTENT_GADGET_STATE_CHANGE;

import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.*;

@QuestValueContent(QUEST_CONTENT_GADGET_STATE_CHANGE)
public class ContentGadgetStateChange extends BaseContent {
    @Override
    public boolean execute(
            GameQuest quest, QuestData.QuestContentCondition condition, String paramStr, int... params) {
        var gadget = condition.getParam();
        if (params.length < 3 || gadget == null || gadget.length < 2
                || gadget[0] != params[0] || gadget[1] != params[1]) {
            return false;
        }

        var requiredState = condition.getParamStr();
        return requiredState == null || requiredState.isBlank()
                || requiredState.equals(Integer.toString(params[2]));
    }
}
