package emu.grasscutter.data.excels;

import com.google.gson.annotations.SerializedName;
import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@ResourceType(name = "ExpeditionDataExcelConfigData.json")
@Getter
public class ExpeditionData extends GameResource {
    @SerializedName(value = "ID", alternate = {"id"})
    @Getter(onMethod_ = @Override)
    private int id;

    @SerializedName(value = "city_id", alternate = {"cityId"})
    private int cityId;
}
