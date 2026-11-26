package emu.grasscutter.data.excels;

import com.google.gson.annotations.SerializedName;
import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;

@ResourceType(name = "NpcFirstMetExcelConfigData.json")
public class NpcFirstMetData extends GameResource {
    @SerializedName(value = "id", alternate = "Id")
    private int id;

    @Override
    public int getId() {
        return this.id;
    }
}
