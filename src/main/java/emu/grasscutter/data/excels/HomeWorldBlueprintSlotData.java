package emu.grasscutter.data.excels;

import com.google.gson.annotations.SerializedName;
import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;

@ResourceType(name = "HomeWorldBlueprintSlotExcelConfigData.json")
public class HomeWorldBlueprintSlotData extends GameResource {
    @SerializedName(value = "slotId", alternate = "SlotId")
    private int slotId;

    @Override
    public int getId() {
        return this.slotId;
    }
}
