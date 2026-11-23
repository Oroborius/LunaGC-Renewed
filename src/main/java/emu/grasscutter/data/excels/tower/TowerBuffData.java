package emu.grasscutter.data.excels.tower;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "TowerBuffExcelConfigData.json")
public class TowerBuffData extends GameResource {
    private int towerBuffId;
    private int buffId;
    private String lastingType;

    @Override
    public int getId() {
        return towerBuffId;
    }

    public boolean lastsForFloor() {
        return "TOWER_BUFF_LASTING_FLOOR".equals(lastingType);
    }
}
