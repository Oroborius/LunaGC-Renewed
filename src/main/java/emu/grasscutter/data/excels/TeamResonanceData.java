package emu.grasscutter.data.excels;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;

@ResourceType(name = "TeamResonanceExcelConfigData.json")
public class TeamResonanceData extends GameResource {
    private int teamResonanceId;
    private float[] paramList;

    @Override
    public int getId() {
        return this.teamResonanceId;
    }

    public float getPrimaryBonus() {
        return this.paramList == null || this.paramList.length == 0 ? 0f : this.paramList[0];
    }
}
