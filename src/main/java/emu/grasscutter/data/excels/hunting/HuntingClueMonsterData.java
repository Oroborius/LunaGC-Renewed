package emu.grasscutter.data.excels.hunting;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "HuntingClueMonsterExcelConfigData.json")
public class HuntingClueMonsterData extends GameResource {
    private int configId;
    private boolean isClueMonster;
    private int monsterId;
    private int monsterGroupId;
    private int reviseLevelId;
    private int level;
    private String groupType;

    @Override
    public int getId() {
        return configId;
    }
}
