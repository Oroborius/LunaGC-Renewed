package emu.grasscutter.data.excels;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "GalleryExcelConfigData.json")
public class GalleryData extends GameResource {
    private int id;
    private int sceneId;
    private int controlGroupId;
    private int duration;
    private String type;
    private String[] param;
}
