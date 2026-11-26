package emu.grasscutter.data.excels.hunting;

import com.google.gson.annotations.SerializedName;
import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "ReputationRequestExcelConfigData.json")
public final class ReputationRequestData extends GameResource {
    @SerializedName("RequestId") private int requestId;
    @SerializedName("GroupId") private int groupId;
    @SerializedName("QuestId") private int questId;
    private int npcId;
    private int rewardId;

    @Override
    public int getId() {
        return requestId;
    }
}
