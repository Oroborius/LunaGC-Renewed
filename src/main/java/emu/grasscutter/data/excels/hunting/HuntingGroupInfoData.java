package emu.grasscutter.data.excels.hunting;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "HuntingGroupInfoExcelConfigData.json")
public class HuntingGroupInfoData extends GameResource {
    private int groupId;
    private int regionId;
    private String pointType;
    private int[] refIndex;

    @Override
    public int getId() {
        return groupId;
    }
}
