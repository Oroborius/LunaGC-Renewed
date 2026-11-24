package emu.grasscutter.data.excels;

import com.google.gson.annotations.SerializedName;
import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.enums.QuestState;
import java.util.List;
import lombok.Getter;

@ResourceType(name = "ExpeditionDataExcelConfigData.json")
@Getter
public class ExpeditionData extends GameResource {
    @SerializedName(value = "ID", alternate = {"id"})
    @Getter(onMethod_ = @Override)
    private int id;

    @SerializedName(value = "city_id", alternate = {"cityId"})
    private int cityId;

    private List<OpenCondition> openConditionVec = List.of();

    private static class OpenCondition {
        private String type;
        private int para;
        private int para2;

        boolean isMet(Player player) {
            if (type == null || type.isEmpty() || type.equals("EXP_OPEN_COND_LEVEL")) {
                return player.getLevel() >= para;
            }
            return switch (type) {
                case "EXP_OPEN_COND_NONE" -> true;
                case "EXP_OPEN_COND_POINT" -> player.getUnlockedScenePoints(para2).contains(para);
                case "EXP_OPEN_COND_QUEST" -> {
                    var quest = player.getQuestManager().getQuestById(para);
                    yield quest != null && quest.getState() == QuestState.QUEST_STATE_FINISHED;
                }
                default -> false;
            };
        }
    }

    public boolean isUnlocked(Player player) {
        return openConditionVec.stream().allMatch(condition -> condition.isMet(player));
    }
}
