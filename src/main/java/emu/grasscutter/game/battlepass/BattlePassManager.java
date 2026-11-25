package emu.grasscutter.game.battlepass;

import dev.morphia.annotations.*;
import emu.grasscutter.*;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.*;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.inventory.*;
import emu.grasscutter.game.player.*;
import emu.grasscutter.game.props.*;
import emu.grasscutter.net.proto.BattlePassCycleOuterClass.BattlePassCycle;
import emu.grasscutter.net.proto.BattlePassProductOuterClass.BattlePassProduct;
import emu.grasscutter.net.proto.BattlePassRewardPlanOptionOuterClass.BattlePassRewardPlanOption;
import emu.grasscutter.net.proto.BattlePassRewardTakeOptionOuterClass.BattlePassRewardTakeOption;
import emu.grasscutter.net.proto.BattlePassScheduleOuterClass.BattlePassSchedule;
import emu.grasscutter.net.proto.BattlePassUnlockStatusOuterClass.BattlePassUnlockStatus;
import emu.grasscutter.server.packet.send.*;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import lombok.Getter;
import lombok.Setter;
import org.bson.types.ObjectId;

@Entity(value = "battlepass", useDiscriminator = false)
public class BattlePassManager extends BasePlayerDataManager {
    public static final int CURRENT_SCHEDULE_ID = 7000;
    private static final LocalTime MISSION_RESET_TIME = LocalTime.of(4, 0);

    @Id @Getter private ObjectId id;

    @Indexed private int ownerUid;
    @Getter private int point;
    @Getter private int cyclePoints; // Weekly maximum cap
    private int lastMissionReset;
    @Transient private int nextMissionReset;
    @Getter private int level;

    @Getter private boolean viewed = true;
    private boolean paid;
    @Getter @Setter private int battlePassPlan = 4;

    private Map<Integer, BattlePassMission> missions;
    private Map<Integer, BattlePassReward> takenRewards;

    @Deprecated // Morphia only
    public BattlePassManager() {}

    public BattlePassManager(Player player) {
        super(player);
        this.ownerUid = player.getUid();
    }

    public void setPlayer(Player player) {
        this.player = player;
        this.ownerUid = player.getUid();
    }

    public void updateViewed() {
        this.viewed = true;
    }

    public boolean setLevel(int level) {
        if (level >= 0 && level <= GameConstants.BATTLE_PASS_MAX_LEVEL) {
            this.level = level;
            this.point = 0;
            this.player.sendPacket(new PacketBattlePassCurScheduleUpdateNotify(this.player));
            return true;
        }
        return false;
    }

    public void addPoints(int points) {
        this.addPointsDirectly(points, false);

        this.player.sendPacket(new PacketBattlePassCurScheduleUpdateNotify(player));
        this.save();
    }

    public synchronized void addPointsDirectly(int points, boolean countsTowardWeeklyCap) {
        int remainingLevelPoints = (GameConstants.BATTLE_PASS_MAX_LEVEL - this.level)
                * GameConstants.BATTLE_PASS_POINT_PER_LEVEL - this.point;
        int amount = Math.min(points, remainingLevelPoints);
        if (countsTowardWeeklyCap) {
            amount = Math.min(amount, GameConstants.BATTLE_PASS_POINT_PER_WEEK - this.cyclePoints);
        }

        if (amount <= 0) {
            return;
        }

        if (countsTowardWeeklyCap) {
            this.cyclePoints += amount;
        }
        int total = this.point + amount;
        this.level += total / GameConstants.BATTLE_PASS_POINT_PER_LEVEL;
        this.point = total % GameConstants.BATTLE_PASS_POINT_PER_LEVEL;
    }

    /**
     * Checks and completes the daily login mission (ID: 72001) if unfinished.
     */
    public void checkLoginMission() {
        BattlePassMission loginMission = this.loadMissionById(72001);
        if (loginMission.getStatus() == BattlePassMissionStatus.MISSION_STATUS_UNFINISHED) {
            loginMission.setProgress(1);
            loginMission.setStatus(BattlePassMissionStatus.MISSION_STATUS_FINISHED);
            this.save();
        }
    }

    public Map<Integer, BattlePassMission> getMissions() {
        if (this.missions == null) this.missions = new HashMap<>();

        if (GameData.getBattlePassMissionDataMap() != null) {
            for (BattlePassMissionData data : GameData.getBattlePassMissionDataMap().values()) {
                if (data.isValidRefreshType()) {
                    this.missions.computeIfAbsent(data.getId(), BattlePassMission::new);
                }
            }
        }

        // Auto-complete login quest so it unlocks 1/1
        checkLoginMission();

        return this.missions;
    }

    public BattlePassMission loadMissionById(int id) {
        if (this.missions == null) this.missions = new HashMap<>();
        return this.missions.computeIfAbsent(id, BattlePassMission::new);
    }

    public boolean hasMission(int id) {
        return getMissions().containsKey(id);
    }

    public boolean isPaid() {
        return true;
    }

    public Map<Integer, BattlePassReward> getTakenRewards() {
        if (this.takenRewards == null) this.takenRewards = new HashMap<>();
        return this.takenRewards;
    }

    public void triggerMission(WatcherTriggerType triggerType) {
        getPlayer().getServer().getBattlePassSystem().triggerMission(getPlayer(), triggerType);
    }

    public void triggerMission(WatcherTriggerType triggerType, int param, int progress) {
        emu.grasscutter.game.player.ProgressTriggers.onEvent(getPlayer(), triggerType, param, progress, 0);
        getPlayer()
                .getServer()
                .getBattlePassSystem()
                .triggerMission(getPlayer(), triggerType, param, progress);
    }

    public synchronized void takeMissionPoint(List<Integer> missionIdList) {
        if (missionIdList == null || missionIdList.isEmpty() 
                || missionIdList.size() > GameData.getBattlePassMissionDataMap().size()) {
            return;
        }

        List<BattlePassMission> updatedMissions = new ArrayList<>(missionIdList.size());

        for (int id : missionIdList) {
            if (!this.hasMission(id)) {
                continue;
            }

            BattlePassMission mission = this.loadMissionById(id);

            if (mission.getData() == null) {
                this.getMissions().remove(mission.getId());
                continue;
            }

            if (mission.getStatus() == BattlePassMissionStatus.MISSION_STATUS_FINISHED) {
                this.addPointsDirectly(mission.getData().getAddPoint(), mission.getData().isCycleRefresh());
                mission.setStatus(BattlePassMissionStatus.MISSION_STATUS_POINT_TAKEN);
                updatedMissions.add(mission);
            }
        }

        if (!updatedMissions.isEmpty()) {
            this.save();
            getPlayer().sendPacket(new PacketBattlePassMissionUpdateNotify(updatedMissions));
            getPlayer().sendPacket(new PacketBattlePassCurScheduleUpdateNotify(getPlayer()));
        }
    }

    private void takeRewardsFromSelectChest(
            ItemData rewardItemData, int index, ItemParamData entry, List<GameItem> rewardItems) {
        if (rewardItemData.getItemUse().size() < 1) {
            return;
        }

        String[] choices = rewardItemData.getItemUse().get(0).getUseParam()[0].split(",");
        if (choices.length < index || index <= 0) {
            return;
        }

        int chosenId = Integer.parseInt(choices[index - 1]);

        if (rewardItemData.getItemUse().get(0).getUseOp() == ItemUseOp.ITEM_USE_ADD_SELECT_ITEM) {
            GameItem rewardItem =
                    new GameItem(GameData.getItemDataMap().get(chosenId), entry.getItemCount());
            rewardItems.add(rewardItem);
        } else if (rewardItemData.getItemUse().get(0).getUseOp()
                == ItemUseOp.ITEM_USE_GRANT_SELECT_REWARD) {
            RewardData selectedReward = GameData.getRewardDataMap().get(chosenId);

            for (var r : selectedReward.getRewardItemList()) {
                GameItem rewardItem =
                        new GameItem(GameData.getItemDataMap().get(r.getItemId()), r.getItemCount());
                rewardItems.add(rewardItem);
            }
        } else {
            Grasscutter.getLogger().error("Invalid chest type for BP reward.");
        }
    }

    public synchronized void takeReward(List<BattlePassRewardTakeOption> takeOptionList) {
        if (takeOptionList == null || takeOptionList.isEmpty()) {
            getPlayer().sendPacket(new PacketTakeBattlePassRewardRsp(List.of(), null));
            return;
        }

        int plan = this.getBattlePassPlan();
        if (plan <= 0 || plan > 4) {
            plan = 4;
        }

        List<BattlePassRewardTakeOption> acceptedOptions = new ArrayList<>();
        List<GameItem> rewardItems = new ArrayList<>();

        for (BattlePassRewardTakeOption option : takeOptionList) {
            var tag = option.getTag();
            if (tag == null) continue;

            int level = tag.getLevel();
            if (level <= 0 || level > this.getLevel()) {
                Grasscutter.getLogger()
                        .debug(
                                "BP takeReward: level {} not reached yet (current level {}).",
                                level,
                                this.getLevel());
                continue;
            }

            // The client echoes the plan it is showing; fall back to the stored one when unset.
            int optionPlan = option.getBattlePassPlan();
            if (optionPlan <= 0 || optionPlan > 4) {
                optionPlan = plan;
            }

            boolean isPaidReward = tag.getUnlockStatus() == BattlePassUnlockStatus.BattlePassUnlockSTATUS_BATTLE_PASS_UNLOCK_PAID;
            if (isPaidReward && !this.isPaid()) {
                continue;
            }

            int lookupKey = optionPlan * 100 + level;
            BattlePassRewardData rewardData = GameData.getBattlePassRewardDataMap().get(lookupKey);
            if (rewardData == null) {
                rewardData = GameData.getBattlePassRewardDataMap().get(100 + level);
                if (rewardData == null) {
                    Grasscutter.getLogger()
                            .debug(
                                    "BP takeReward: no reward config for plan {} level {}.",
                                    optionPlan,
                                    level);
                    continue;
                }
            }

            List<Integer> rewardIdsToGrant = new ArrayList<>();
            List<Integer> candidateList = isPaidReward ? rewardData.getPaidRewardIdList() : rewardData.getFreeRewardIdList();

            if (candidateList == null || candidateList.isEmpty()) {
                continue;
            }

            if (tag.getRewardId() != 0) {
                if (candidateList.contains(tag.getRewardId()) && !this.getTakenRewards().containsKey(tag.getRewardId())) {
                    rewardIdsToGrant.add(tag.getRewardId());
                }
            } else {
                for (int rid : candidateList) {
                    if (rid != 0 && !this.getTakenRewards().containsKey(rid)) {
                        rewardIdsToGrant.add(rid);
                    }
                }
            }

            if (rewardIdsToGrant.isEmpty()) {
                continue;
            }

            boolean grantedAny = false;
            for (int rid : rewardIdsToGrant) {
                RewardData reward = GameData.getRewardDataMap().get(rid);
                if (reward == null) continue;

                int previousItemCount = rewardItems.size();
                for (var entry : reward.getRewardItemList()) {
                    ItemData itemData = GameData.getItemDataMap().get(entry.getItemId());
                    if (itemData == null || entry.getItemCount() <= 0) continue;

                    if (itemData.getMaterialType() == MaterialType.MATERIAL_SELECTABLE_CHEST) {
                        this.takeRewardsFromSelectChest(itemData, option.getOptionIdx(), entry, rewardItems);
                    } else {
                        rewardItems.add(new GameItem(itemData, entry.getItemCount()));
                    }
                }

                if (rewardItems.size() == previousItemCount) continue;

                BattlePassReward bpReward = new BattlePassReward(level, rid, isPaidReward);
                this.getTakenRewards().put(rid, bpReward);
                grantedAny = true;
            }

            if (grantedAny) {
                acceptedOptions.add(option);
            }
        }

        if (!rewardItems.isEmpty()) {
            this.save();
            getPlayer().getInventory().addItems(rewardItems);
            getPlayer().sendPacket(new PacketBattlePassCurScheduleUpdateNotify(getPlayer()));
        }

        if (acceptedOptions.isEmpty()) {
            Grasscutter.getLogger()
                    .warn(
                            "BP takeReward: none of the {} requested reward option(s) could be granted "
                                    + "(level {}, plan {}).",
                            takeOptionList.size(),
                            this.getLevel(),
                            plan);
        }

        getPlayer().sendPacket(new PacketTakeBattlePassRewardRsp(acceptedOptions, rewardItems));
    }

    public synchronized int buyLevels(int requestedLevels) {
        int boughtLevels = Math.min(requestedLevels, GameConstants.BATTLE_PASS_MAX_LEVEL - this.level);
        if (boughtLevels <= 0) {
            return 0;
        }

        int price = GameConstants.BATTLE_PASS_LEVEL_PRICE * boughtLevels;
        int balance = this.player.getPrimogems();
        if (balance < price || !this.player.setPrimogems(balance - price)) {
            return 0;
        }

        this.level += boughtLevels;
        if (this.level == GameConstants.BATTLE_PASS_MAX_LEVEL) {
            this.point = 0;
        }
        this.player.save();
        this.save();
        this.player.sendPacket(new PacketBattlePassCurScheduleUpdateNotify(this.player));
        return boughtLevels;
    }

    public synchronized void refreshMissions(int now) {
        if (now < this.nextMissionReset) {
            return;
        }

        var zone = ZoneId.systemDefault();
        var day = missionDay(now, zone);
        int previousReset = this.lastMissionReset == 0
                ? this.player.getLastDailyReset() : this.lastMissionReset;
        var previousDay = missionDay(previousReset, zone);
        this.nextMissionReset = (int) day.plusDays(1).atTime(MISSION_RESET_TIME)
                .atZone(zone).toEpochSecond();
        if (!day.isAfter(previousDay)) {
            return;
        }

        boolean newWeek = startOfMissionWeek(day).isAfter(startOfMissionWeek(previousDay));
        if (newWeek) {
            this.cyclePoints = 0;
        }

        var updated = new ArrayList<BattlePassMission>();
        for (var mission : this.getMissions().values()) {
            var data = mission.getData();
            if (data != null && (data.isDaily() || (newWeek && data.isWeekly()))) {
                mission.setProgress(0);
                mission.setStatus(BattlePassMissionStatus.MISSION_STATUS_UNFINISHED);
                updated.add(mission);
            }
        }

        this.lastMissionReset = now;
        this.checkLoginMission();
        this.save();
        this.player.sendPacket(new PacketBattlePassMissionUpdateNotify(updated));
        this.player.sendPacket(new PacketBattlePassCurScheduleUpdateNotify(this.player));
    }

    private static LocalDate missionDay(int time, ZoneId zone) {
        var local = LocalDateTime.ofInstant(Instant.ofEpochSecond(time), zone);
        return local.minusHours(MISSION_RESET_TIME.getHour()).toLocalDate();
    }

    private static LocalDate startOfMissionWeek(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    public BattlePassSchedule getScheduleProto() {
        int now = (int) Instant.now().getEpochSecond();
        var zone = ZoneId.systemDefault();
        var week = startOfMissionWeek(missionDay(now, zone));
        int cycleBegin = (int) week.atTime(MISSION_RESET_TIME).atZone(zone).toEpochSecond();
        int cycleEnd = (int) week.plusWeeks(1).atTime(MISSION_RESET_TIME).atZone(zone).toEpochSecond();

        BattlePassProduct productInfo = BattlePassProduct.newBuilder()
                .setNormalProductId("ys_glb_bp_normal_tier10")
                .setExtraProductId("ys_glb_bp_extra_tier20")
                .setUpgradeProductId("ys_glb_bp_upgrade_tier12")
                .setLJKGANJLFNJ("ysglbbpextradiscounttierbp15")
                .setLGOGOFAFJBK("ysglbbpnormaldiscounttierbp5")
                .build();

        BattlePassSchedule.Builder schedule =
                BattlePassSchedule.newBuilder()
                        .setScheduleId(CURRENT_SCHEDULE_ID)
                        .setLevel(this.getLevel())
                        .setPoint(this.getPoint())
                        .setCurCyclePoints(this.getCyclePoints())
                        .setBeginTime(now - (7 * 86400))
                        .setEndTime(now + (35 * 86400))
                        .setIsViewed(this.isViewed())
                        .setProductInfo(productInfo)
                        .setUnlockStatus(
                                this.isPaid()
                                        ? BattlePassUnlockStatus.BattlePassUnlockSTATUS_BATTLE_PASS_UNLOCK_PAID
                                        : BattlePassUnlockStatus.BattlePassUnlockSTATUS_BATTLE_PASS_UNLOCK_FREE)
                        .setCurCycle(
                                BattlePassCycle.newBuilder()
                                        .setBeginTime(cycleBegin)
                                        .setEndTime(cycleEnd)
                                        .setCycleIdx(4));

        for (int i = 1; i <= 5; i++) {
            schedule.addRewardPlanOptionList(
                    BattlePassRewardPlanOption.newBuilder()
                            .setBattlePassPlan(this.getBattlePassPlan())
                            .setFBHFDJJIDBD(i)
                            .build());
        }

        for (BattlePassReward reward : getTakenRewards().values()) {
            schedule.addRewardTakenList(reward.toProto());
        }

        return schedule.build();
    }

    public void save() {
        DatabaseHelper.saveBattlePass(this);
    }
}