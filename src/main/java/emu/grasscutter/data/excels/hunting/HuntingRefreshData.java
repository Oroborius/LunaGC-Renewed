package emu.grasscutter.data.excels.hunting;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "HuntingRefreshExcelConfigData.json")
public class HuntingRefreshData extends GameResource {
    private String difficulty;
    private int id;
    private int cityId;
    private int regionId;
    private int finishRewardId;
}
