package emu.grasscutter.data.excels.hunting;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "HuntingRegionExcelConfigData.json")
public class HuntingRegionData extends GameResource {
    private int id;
    private float[] centerPosList;
    private int centerRadius;
    private int[] clueGroup;
    private int[] safeClueGroup;
    private int[] destinationGroup;
    private int[] safeDestinationGroup;
}
