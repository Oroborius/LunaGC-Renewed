package emu.grasscutter.data.excels.hunting;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "ReputationCityExcelConfigData.json")
public class ReputationCityData extends GameResource {
    private int cityId;
    private int virtualItemId;

    @Override
    public int getId() {
        return cityId;
    }
}
