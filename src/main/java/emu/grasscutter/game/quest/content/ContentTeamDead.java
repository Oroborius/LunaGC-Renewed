package emu.grasscutter.game.quest.content;

import static emu.grasscutter.game.quest.enums.QuestContent.QUEST_CONTENT_TEAM_DEAD;

import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.*;

/** Met when the whole active team has fallen (reported once per wipe by the avatar entity). */
@QuestValueContent(QUEST_CONTENT_TEAM_DEAD)
public class ContentTeamDead extends BaseContent {
    @Override
    public boolean execute(
            GameQuest quest, QuestData.QuestContentCondition condition, String paramStr, int... params) {
        return params.length > 0 && params[0] == 1;
    }
}
