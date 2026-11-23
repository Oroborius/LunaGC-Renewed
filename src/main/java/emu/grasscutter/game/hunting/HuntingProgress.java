package emu.grasscutter.game.hunting;

import dev.morphia.annotations.Entity;
import java.util.ArrayList;
import java.util.List;

@Entity(useDiscriminator = false)
public class HuntingProgress {
    long offerWeek;
    int weeklyClaims;
    int cityId;
    int refreshId;
    int monsterConfigId;
    int clueCount;
    int deadline;
    boolean defeated;
    List<Integer> groups = new ArrayList<>();
    List<Long> claimedOffers = new ArrayList<>();
}
