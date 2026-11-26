package emu.grasscutter.data.excels.hunting;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "ReputationLevelExcelConfigData.json")
public class ReputationLevelData extends GameResource {
    private int id;
    private int cityId;
    private int level;
    private int nextLevelExp;
    private int rewardId;
}
