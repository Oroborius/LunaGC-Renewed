package emu.grasscutter.data.excels;

import emu.grasscutter.data.*;
import emu.grasscutter.data.common.ItemParamData;
import lombok.*;

/** One level of a world offering (e.g. the Frostbearing Tree): item cost and reward to reach it. */
@ResourceType(name = "OfferingLevelUpExcelConfigData.json")
@Getter
@Setter
public class OfferingLevelUpData extends GameResource {
    private int offeringId;
    private int level;
    private int rewardId;
    private ItemParamData[] consumeItemConfigVec;
    private OfferingCond[] condVec;

    @Override
    public int getId() {
        return (offeringId << 8) + level;
    }

    @Getter
    public static class OfferingCond {
        private String param;
        private String actionType;
    }
}
