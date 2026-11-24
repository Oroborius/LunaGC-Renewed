package emu.grasscutter.game.tower;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.tower.TowerBuffData;
import emu.grasscutter.data.excels.tower.TowerLevelData;
import emu.grasscutter.data.excels.tower.TowerRewardData;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.net.proto.ItemParamOuterClass.ItemParam;
import emu.grasscutter.game.dungeons.*;
import emu.grasscutter.game.player.*;
import emu.grasscutter.game.props.FightProperty;
import emu.grasscutter.game.props.WatcherTriggerType;
import emu.grasscutter.net.proto.PropChangeReasonOuterClass.PropChangeReason;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.packet.send.*;
import java.util.*;
import lombok.*;

public class TowerManager extends BasePlayerManager {
    private static final List<DungeonSettleListener> towerDungeonSettleListener =
            List.of(new TowerDungeonSettleListener());

    private static final List<Integer> BENEDICTION_CHOICES = List.of(4, 28, 18);

    private final List<TowerBuffData> benedictions = new ArrayList<>();
    private int selectedBenediction;
    private final List<Integer> activeBenedictionUids = new ArrayList<>();

    private int currentPossibleStars = 0;
    private int rewardGroup;
    private int selectedScheduleId;
    private long selectedScheduleStart;
    @Getter private boolean inProgress;
    @Getter private int currentTimeLimit;

    public TowerManager(Player player) {
        super(player);
    }

    public TowerData getTowerData() {
        return this.getPlayer().getTowerData();
    }

    public int getCurrentFloorId() {
        return this.getTowerData().currentFloorId;
    }

    /** floor number: 1 - 12 * */
    public int getCurrentFloorNumber() {
        return GameData.getTowerFloorDataMap().get(getCurrentFloorId()).getFloorIndex();
    }

    public int getCurrentLevelId() {
        return this.getTowerData().currentLevelId + this.getTowerData().currentLevel;
    }

    /** form 1-3 */
    public int getCurrentLevel() {
        return this.getTowerData().currentLevel + 1;
    }

    public void onTick() {
        var challenge = player.getScene().getChallenge();
        if (!inProgress || challenge == null || !challenge.inProgress()) return;

        // Check star conditions and notify client if any failed.
        int stars = getCurLevelStars();
        while (stars < currentPossibleStars) {
            player
                    .getSession()
                    .send(
                            new PacketTowerLevelStarCondNotify(
                                    getTowerData().currentFloorId, getCurrentLevel(), currentPossibleStars));
            currentPossibleStars--;
        }
    }

    public void onBegin() {
        var challenge = player.getScene().getChallenge();
        inProgress = true;
        currentTimeLimit = challenge.getTimeLimit();

        // The abyss hands every character a full burst at the start of a chamber.
        this.fillTeamEnergy();
    }

    /**
     * Fills the burst gauge of everyone on the team, as entering a chamber does in the game.
     *
     * <p>Guarded at every step because this runs inside {@link
     * emu.grasscutter.game.dungeons.challenge.WorldChallenge#start()}: throwing here would stop the
     * challenge starting at all, which costs the whole chamber rather than one burst. A depot can be
     * null, and so can its element - the element-less Traveler is the standing example.
     */
    private void fillTeamEnergy() {
        player
                .getTeamManager()
                .getActiveTeam()
                .forEach(
                        entity -> {
                            var depot = entity.getAvatar().getSkillDepot();
                            if (depot == null) return;

                            // Nightsoul characters spend a separate gauge, and addEnergy would top up
                            // an elemental one they never use.
                            var energySkill = depot.getEnergySkillData();
                            if (energySkill != null && energySkill.getSpecialEnergyMin() > 0) {
                                entity.addSpecialEnergy(
                                        entity.getFightProperty(FightProperty.FIGHT_PROP_MAX_SPECIAL_ENERGY));
                                return;
                            }

                            var element = depot.getElementType();
                            if (element == null) return;

                            float max = entity.getFightProperty(element.getMaxEnergyProp());
                            if (max <= 0) return;

                            entity.addEnergy(
                                    max, PropChangeReason.PropChangeReason_PROP_CHANGE_ABILITY, true);
                        });
    }

    public void onEnd() {
        inProgress = false;
    }

    public synchronized Map<Integer, TowerLevelRecord> getRecordMap() {
        Map<Integer, TowerLevelRecord> recordMap = getTowerData().recordMap;
        if (recordMap == null || recordMap.size() == 0) {
            recordMap = new HashMap<>();
            recordMap.put(1001, new TowerLevelRecord(1001));
            getTowerData().recordMap = recordMap;
        }
        var system = player.getServer().getTowerSystem();
        var schedule = system.getCurrentTowerScheduleData();
        if (schedule == null) return recordMap;

        var data = getTowerData();
        int scheduleId = schedule.getScheduleId();
        long scheduleStart = system.getScheduleStartTime().getTime();
        if (data.recordScheduleId != scheduleId || data.recordScheduleStart != scheduleStart) {
            var retainedFloors = new HashSet<>(schedule.getEntranceFloorId());
            if (data.recordScheduleId == 0) {
                // Existing saves have no cycle marker. Retain records for the currently offered floors.
                retainedFloors.addAll(system.getScheduleFloors());
            }
            recordMap.keySet().retainAll(retainedFloors);
            data.recordScheduleId = scheduleId;
            data.recordScheduleStart = scheduleStart;
            player.save();
        }
        return recordMap;
    }

    public boolean canContinueSelectedFloor() {
        var system = player.getServer().getTowerSystem();
        var schedule = system.getCurrentTowerScheduleData();
        return schedule != null
                && (schedule.getEntranceFloorId().contains(getCurrentFloorId())
                        || (selectedScheduleId == schedule.getScheduleId()
                                && selectedScheduleStart == system.getScheduleStartTime().getTime()
                                && system.getScheduleFloors().contains(getCurrentFloorId())));
    }

    public boolean canSelectFloor(int floorId) {
        var system = player.getServer().getTowerSystem();
        var floors = system.getAllFloors();
        var records = getRecordMap();
        if (!GameData.getTowerFloorDataMap().containsKey(floorId) || !floors.contains(floorId)) {
            return false;
        }
        var spireFloors = system.getScheduleFloors();
        if (!spireFloors.isEmpty() && spireFloors.getFirst() == floorId) {
            return canEnterScheduleFloor();
        }
        return floors.getFirst() == floorId || records.containsKey(floorId);
    }

    public void teamSelect(int floor, List<List<Long>> towerTeams) {
        getRecordMap();
        resetBenedictions();
        var floorData = GameData.getTowerFloorDataMap().get(floor);
        getTowerData().currentFloorId = floorData.getFloorId();
        getTowerData().currentLevel = 0;
        getTowerData().currentLevelId =
                GameData.getTowerLevelDataMap().values().stream()
                        .filter(
                                x -> x.getLevelGroupId() == floorData.getLevelGroupId() && x.getLevelIndex() == 1)
                        .findFirst()
                        .map(TowerLevelData::getId)
                        .orElse(0);

        if (getTowerData().entryScene == 0) {
            getTowerData().entryScene = player.getSceneId();
        }

        var system = player.getServer().getTowerSystem();
        var schedule = system.getCurrentTowerScheduleData();
        rewardGroup = schedule == null ? 0 : schedule.getRewardGroup();
        selectedScheduleId = schedule == null ? 0 : schedule.getScheduleId();
        selectedScheduleStart = system.getScheduleStartTime().getTime();
        player.getTeamManager().setupTemporaryTeam(towerTeams);
    }

    public TowerLevelData getCurrentTowerLevelDataMap() {
        return GameData.getTowerLevelDataMap().get(getCurrentLevelId());
    }

    public int getCurrentMonsterLevel() {
        // monsterLevel given in TowerLevelExcelConfigData.json is off by one.
        return getCurrentTowerLevelDataMap().getMonsterLevel() + 1;
    }

    public void enterLevel(int enterPointId) {
        var levelData = getCurrentTowerLevelDataMap();
        if (levelData == null || !canContinueSelectedFloor()) {
            player.sendPacket(new PacketTowerEnterLevelRsp(Retcode.RET_TOWER_FLOOR_NOT_OPEN));
            return;
        }

        var dungeonId = levelData.getDungeonId();

        removeBenedictionEffects();
        benedictions.removeIf(buff -> !buff.lastsForFloor());
        selectedBenediction = 0;
        notifyCurLevelRecordChange();
        // use team user choose
        player.getTeamManager().useTemporaryTeam(0);
        player
                .getServer()
                .getDungeonSystem()
                .handoffDungeon(player, dungeonId, towerDungeonSettleListener);

        // make sure user can exit dungeon correctly
        player.getScene().setPrevScene(getTowerData().entryScene);
        player.getScene().setPrevScenePoint(enterPointId);

        player
                .getSession()
                .send(new PacketTowerEnterLevelRsp(getTowerData().currentFloorId, getCurrentLevel(), BENEDICTION_CHOICES));
        // stop using skill
        player.getSession().send(new PacketCanUseSkillNotify(false));
        // notify the cond of stars
        currentPossibleStars = 3;
        player
                .getSession()
                .send(
                        new PacketTowerLevelStarCondNotify(
                                getTowerData().currentFloorId, getCurrentLevel(), currentPossibleStars + 1));
    }

    public Retcode selectBenediction(int buffId) {
        var dungeon = player.getScene().getDungeonManager();
        if (dungeon == null || !dungeon.isTowerDungeon() || inProgress
                || dungeon.isFinishedSuccessfully()) {
            return Retcode.RET_NOT_IN_TOWER_LEVEL;
        }
        if (selectedBenediction != 0) {
            return selectedBenediction == buffId ? Retcode.RET_SUCC : Retcode.RET_ALREADY_HAS_TOWER_BUFF;
        }
        if (!BENEDICTION_CHOICES.contains(buffId)) {
            return Retcode.RET_FAIL;
        }

        var choice = GameData.getTowerBuffDataMap().get(buffId);
        var buff = choice == null ? null : GameData.getBuffDataMap().get(choice.getBuffId());
        if (buff == null) {
            return Retcode.RET_FAIL;
        }

        selectedBenediction = buffId;
        benedictions.add(choice);
        activeBenedictionUids.add(player.getBuffManager().addTowerBuff(buff));
        return Retcode.RET_SUCC;
    }

    public void applyBenedictionEffects() {
        if (!activeBenedictionUids.isEmpty()) {
            return;
        }
        for (var choice : benedictions) {
            var data = GameData.getBuffDataMap().get(choice.getBuffId());
            if (data != null) {
                activeBenedictionUids.add(player.getBuffManager().addTowerBuff(data));
            }
        }
    }

    public void removeBenedictionEffects() {
        activeBenedictionUids.forEach(player.getBuffManager()::removeTowerBuff);
        activeBenedictionUids.clear();
    }

    private void resetBenedictions() {
        removeBenedictionEffects();
        benedictions.clear();
        selectedBenediction = 0;
    }

    public void notifyCurLevelRecordChange() {
        player
                .getSession()
                .send(
                        new PacketTowerCurLevelRecordChangeNotify(
                                getTowerData().currentFloorId, getCurrentLevel()));
    }

    public int getCurLevelStars() {
        var scene = player.getScene();
        var challenge = scene.getChallenge();
        if (challenge == null) {
            Grasscutter.getLogger().error("getCurLevelStars: no challenge registered!");
            return 0;
        }

        var levelData = getCurrentTowerLevelDataMap();
        // 0-based indexing. "star" = 0 means checking for 1-star conditions.
        int star;
        for (star = 2; star >= 0; star--) {
            var cond = levelData.getCondType(star);
            if (cond == TowerLevelData.TowerCondType.TOWER_COND_CHALLENGE_LEFT_TIME_MORE_THAN) {
                var params = levelData.getTimeCond(star);
                var timeRemaining =
                        challenge.getTimeLimit() - (scene.getSceneTimeSeconds() - challenge.getStartedAt());
                if (timeRemaining >= params.getMinimumTimeInSeconds()) {
                    break;
                }
            } else if (cond == TowerLevelData.TowerCondType.TOWER_COND_LEFT_HP_GREATER_THAN) {
                var params = levelData.getHpCond(star);
                var hpPercent = challenge.getGuardEntityHpPercent();
                if (hpPercent >= params.getMinimumHpPercentage()) {
                    break;
                }
            } else {
                Grasscutter.getLogger()
                        .error(
                                "getCurLevelStars: Tower level {} has no or unknown condition defined for {} stars",
                                getCurrentLevelId(),
                                star + 1);
                continue;
            }
        }
        return star + 1;
    }

    public synchronized Retcode claimFloorStarRewards(int floorId) {
        var system = player.getServer().getTowerSystem();
        var schedule = system.getCurrentTowerScheduleData();
        var floor = GameData.getTowerFloorDataMap().get(floorId);
        if (schedule == null || floor == null || !system.getAllFloors().contains(floorId)) {
            return Retcode.RET_TOWER_FLOOR_NOT_OPEN;
        }

        var record = getRecordMap().get(floorId);
        if (record == null) {
            return Retcode.RET_TOWER_NO_FLOOR_STAR_RECORD;
        }

        var floorRewards = GameData.getTowerRewardDataMap()
                .get(TowerRewardData.key(schedule.getRewardGroup(), floor.getFloorIndex()));
        if (floorRewards == null) {
            return Retcode.RET_FAIL;
        }

        int progress = record.getFloorStarRewardProgress();
        int eligible = Math.min(record.getStarCount(), 9);
        if (progress + 3 > eligible) {
            return Retcode.RET_TOWER_STAR_NOT_ENOUGH;
        }

        var rewards = new ArrayList<ItemParamData>();
        for (int stars = progress + 3; stars <= eligible; stars += 3) {
            var reward = GameData.getRewardDataMap().get(floorRewards.getStarRewardId(stars));
            if (reward == null || reward.getRewardItemList() == null || reward.getRewardItemList().isEmpty()) {
                return Retcode.RET_FAIL;
            }
            for (var item : reward.getRewardItemList()) {
                if (!GameData.getItemDataMap().containsKey(item.getId()) || item.getCount() <= 0) {
                    return Retcode.RET_FAIL;
                }
                rewards.add(item);
            }
        }

        player.getInventory().addItemParamDatas(rewards, ActionReason.TowerFloorStarReward);
        record.setFloorStarRewardProgress(eligible / 3 * 3);
        player.save();
        player.sendPacket(new PacketTowerFloorRecordChangeNotify(record, canEnterScheduleFloor()));
        return Retcode.RET_SUCC;
    }

    public List<ItemParam> grantChamberReward() {
        var record = getRecordMap().get(getCurrentFloorId());
        if (record != null && record.getPassedLevelMap().containsKey(getCurrentLevelId())) {
            return List.of();
        }

        int floor = getCurrentFloorNumber();
        int chamber = getCurrentLevel();
        var floorRewards = GameData.getTowerRewardDataMap().get(TowerRewardData.key(rewardGroup, floor));
        int rewardId = floorRewards == null ? 0 : floorRewards.getChamberRewardId(chamber);
        var reward = GameData.getRewardDataMap().get(rewardId);
        if (reward == null) {
            Grasscutter.getLogger().warn(
                    "Missing Spiral Abyss chamber reward for group {}, floor {}, chamber {} (reward ID {})",
                    rewardGroup, floor, chamber, rewardId);
            return List.of();
        }

        var granted = new ArrayList<ItemParam>();
        for (var item : reward.getRewardItemList()) {
            if (player.getInventory().addItem(item, ActionReason.TowerFirstPassReward)) {
                granted.add(ItemParam.newBuilder().setItemId(item.getId()).setCount(item.getCount()).build());
            }
        }
        return granted;
    }

    public void notifyCurLevelRecordChangeWhenDone(int stars) {
        Map<Integer, TowerLevelRecord> recordMap = this.getRecordMap();
        int currentFloorId = getTowerData().currentFloorId;
        int prevStars = 0;
        if (!recordMap.containsKey(currentFloorId)) {
            recordMap.put(
                    currentFloorId,
                    new TowerLevelRecord(currentFloorId).setLevelStars(getCurrentLevelId(), stars));
        } else {
            // Only update record if better than previous
            var prevRecord = recordMap.get(currentFloorId);
            var passedLevelMap = prevRecord.getPassedLevelMap();
            if (passedLevelMap.containsKey(getCurrentLevelId())) {
                prevStars = prevRecord.getLevelStars(getCurrentLevelId());
            }
            if (!passedLevelMap.containsKey(getCurrentLevelId()) || stars > prevStars) {
                recordMap.put(currentFloorId, prevRecord.setLevelStars(getCurrentLevelId(), stars));
            }
        }

        // Advance Battle Pass "Gain 12 stars in Spiral Abyss" (ID: 40113)
        int starsGained = Math.max(0, stars - prevStars);
        int bpStars = starsGained > 0 ? starsGained : stars;
        if (bpStars > 0) {
            player.getBattlePassManager()
                    .triggerMission(WatcherTriggerType.TRIGGER_TOWER_STARS_NUM, 0, bpStars);
            player.getBattlePassManager()
                    .triggerMission(WatcherTriggerType.TRIGGER_TOWER_STARS_NUM_CROSS_BP_SCHEDULE, 0, bpStars);
        }

        var nextFloorId = this.getNextFloorId();
        var floor = GameData.getTowerFloorDataMap().get(currentFloorId);
        var record = recordMap.get(currentFloorId);
        if (nextFloorId > 0
                && floor != null
                && record.getPassedLevelMap().size() >= 3
                && record.getStarCount() >= floor.getUnlockStarCount()) {
            recordMap.computeIfAbsent(nextFloorId, TowerLevelRecord::new);
        }

        this.getTowerData().currentLevel++;

        if (!this.hasNextLevel()) {
            if (hasNextFloor()) {
                player.getSession().send(new PacketTowerCurLevelRecordChangeNotify(nextFloorId, 1));
            }
        } else {
            player
                    .getSession()
                    .send(new PacketTowerCurLevelRecordChangeNotify(currentFloorId, getCurrentLevel()));
        }
    }

    public boolean hasNextLevel() {
        return getTowerData().currentLevel < 3;
    }

    public int getNextFloorId() {
        return this.player
                .getServer()
                .getTowerSystem()
                .getNextFloorId(this.getTowerData().currentFloorId);
    }

    public boolean hasNextFloor() {
        return canSelectFloor(getNextFloorId());
    }

    public void clearEntry() {
        resetBenedictions();
        getTowerData().entryScene = 0;
    }

    public boolean canEnterScheduleFloor() {
        int lastEntranceFloor = player.getServer().getTowerSystem().getLastEntranceFloor();
        var floor = GameData.getTowerFloorDataMap().get(lastEntranceFloor);
        var record = getRecordMap().get(lastEntranceFloor);
        return floor != null
                && record != null
                && record.getPassedLevelMap().size() >= 3
                && record.getStarCount() >= floor.getUnlockStarCount();
    }

    public void mirrorTeamSetUp(int teamId) {
        removeBenedictionEffects();
        // use team user choose
        player.getTeamManager().useTemporaryTeam(teamId);
        applyBenedictionEffects();
        player.sendPacket(new PacketTowerMiddleLevelChangeTeamNotify());

        // The second half starts with full bursts too.
        this.fillTeamEnergy();
    }
}
