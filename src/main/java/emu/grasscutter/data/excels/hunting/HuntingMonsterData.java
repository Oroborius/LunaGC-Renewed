package emu.grasscutter.data.excels.hunting;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "HuntingMonsterExcelConfigData.json")
public class HuntingMonsterData extends GameResource {
    private String difficulty;
    private int configId;
    private int limitTime;
    private int monsterId;
    private int searchPointNum;
    private int reviseLevelId;
    private int level;
    private int[] cityList;
    private int[] affix;
    private String abilityGroup;

    @Override
    public int getId() {
        return configId;
    }
}
