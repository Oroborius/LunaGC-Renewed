package emu.grasscutter.data.excels;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

/** Daily commissions of a region open once the player finishes this region's unlock quest. */
@Getter
@ResourceType(name = "CityTaskOpenExcelConfigData.json")
public class CityTaskOpenData extends GameResource {
    private int cityId;
    private int questId;

    @Override
    public int getId() {
        return this.cityId;
    }
}
