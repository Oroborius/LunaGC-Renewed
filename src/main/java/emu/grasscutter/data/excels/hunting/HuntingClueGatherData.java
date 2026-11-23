package emu.grasscutter.data.excels.hunting;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "HuntingClueGatherExcelConfigData.json")
public class HuntingClueGatherData extends GameResource {
    private int configId;
    private int gatherId;
    private int gatherGroupId;
    private boolean isClueGather;

    @Override
    public int getId() {
        return configId;
    }
}
