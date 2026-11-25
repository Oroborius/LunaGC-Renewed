package emu.grasscutter.game.quest.content;

import static emu.grasscutter.game.quest.enums.QuestContent.QUEST_CONTENT_CITY_LEVEL_UP;

import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.game.quest.*;

/** Finishes when the Statue of The Seven of city param[0] has reached level param[1]. */
@QuestValueContent(QUEST_CONTENT_CITY_LEVEL_UP)
public class ContentCityLevelUp extends BaseContent {
    @Override
    public boolean execute(
            GameQuest quest, QuestData.QuestContentCondition condition, String paramStr, int... params) {
        int cityId = condition.getParam()[0];
        int level = condition.getParam()[1];
        var cityInfo = quest.getOwner().getSotsManager().getCityInfo(cityId);
        return cityInfo != null && cityInfo.getLevel() >= level;
    }
}
