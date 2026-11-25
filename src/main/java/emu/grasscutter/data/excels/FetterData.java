package emu.grasscutter.data.excels;

import com.google.gson.annotations.SerializedName;
import emu.grasscutter.data.*;
import emu.grasscutter.data.ResourceType.LoadPriority;
import emu.grasscutter.data.common.OpenCondData;
import java.util.List;

@ResourceType(
        name = {
            "FetterInfoExcelConfigData.json",
            "FettersExcelConfigData.json",
            "FetterStoryExcelConfigData.json",
            "PhotographExpressionExcelConfigData.json",
            "PhotographPosenameExcelConfigData.json"
        },
        loadPriority = LoadPriority.HIGHEST)
public class FetterData extends GameResource {
    private int avatarId;
    private int fetterId;
    @SerializedName(value = "openConds", alternate = {"openCond"})
    private List<OpenCondData> openCond;

    @Override
    public int getId() {
        return fetterId;
    }

    public int getAvatarId() {
        return avatarId;
    }

    public List<OpenCondData> getOpenConds() {
        return openCond;
    }

    /** Whether finishing this quest (or parent quest) can unlock any friendship entry. */
    public static boolean isUnlockQuest(int questId, boolean parent) {
        String type = parent ? "FETTER_COND_FINISH_PARENT_QUEST" : "FETTER_COND_FINISH_QUEST";
        for (var data : GameData.getFetterDataMap().values()) {
            if (data.openCond == null) continue;
            for (var cond : data.openCond) {
                if (type.equals(cond.getCondType())
                        && cond.getParamList() != null
                        && cond.getParamList().contains(questId)) return true;
            }
        }
        return false;
    }

    @Override
    public void onLoad() {}
}
