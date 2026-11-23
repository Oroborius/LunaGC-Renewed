package emu.grasscutter.data.excels.tower;

import emu.grasscutter.data.*;
import java.util.List;

@ResourceType(name = "TowerRewardExcelConfigData.json")
public class TowerRewardData extends GameResource {
    private int rewardGroup;
    private int floor;
    private List<Integer> rewardIdRoom;

    @Override
    public int getId() {
        return key(rewardGroup, floor);
    }

    public static int key(int rewardGroup, int floor) {
        return (rewardGroup << 16) | floor;
    }

    public int getChamberRewardId(int chamber) {
        if (rewardIdRoom == null || chamber < 1 || chamber > rewardIdRoom.size()) {
            return 0;
        }
        return rewardIdRoom.get(chamber - 1);
    }
}
