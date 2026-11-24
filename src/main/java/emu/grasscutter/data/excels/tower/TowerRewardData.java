package emu.grasscutter.data.excels.tower;

import emu.grasscutter.data.*;
import java.util.List;

@ResourceType(name = "TowerRewardExcelConfigData.json")
public class TowerRewardData extends GameResource {
    private int rewardGroup;
    private int floor;
    private List<Integer> rewardIdRoom;
    private int rewardId3Stars;
    private int rewardId6Stars;
    private int rewardId9Stars;

    public int getStarRewardId(int stars) {
        return switch (stars) {
            case 3 -> rewardId3Stars;
            case 6 -> rewardId6Stars;
            case 9 -> rewardId9Stars;
            default -> 0;
        };
    }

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
