package emu.grasscutter.data.excels;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import lombok.Getter;

@Getter
@ResourceType(name = "PlayerLevelLockExcelConfigData.json")
public class PlayerLevelLockData extends GameResource {
    private int worldLevel;
    private int playerLevelUpperLimit;
    private int unlockPlayerLevel;
    private int unlockMainQuestId;

    @Override
    public int getId() {
        return this.worldLevel;
    }
}
