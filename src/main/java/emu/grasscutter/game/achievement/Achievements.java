package emu.grasscutter.game.achievement;

import com.github.davidmoten.guavamini.Lists;
import dev.morphia.annotations.*;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.achievement.AchievementData;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.props.WatcherTriggerType;
import emu.grasscutter.net.proto.AchievementOuterClass.Achievement.Status;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.event.player.PlayerCompleteAchievementEvent;
import emu.grasscutter.server.packet.send.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import javax.annotation.Nullable;
import lombok.*;
import org.bson.types.ObjectId;

@Entity("achievements")
@Data
@Builder(builderMethodName = "of")
public class Achievements {
    private static final String SUSPICIOUS_DISH_WATCHER_QUALITY = "2";
    private static final IntSupplier currentTimeSecs =
            () -> (int) (System.currentTimeMillis() / 1000L);
    private static final Achievement INVALID = new Achievement(Status.INVALID, -1, 0, 0, 0);
    @Id private ObjectId id;
    private int uid;
    @Transient private Player player;
    private Map<Integer, Achievement> achievementList;
    @Getter private int finishedAchievementNum;
    private List<Integer> takenGoalRewardIdList;

    public static Achievements getByPlayer(Player player) {
        var achievements =
                player.getAchievements() == null
                        ? DatabaseHelper.getAchievementData(player.getUid())
                        : player.getAchievements();
        if (achievements == null) {
            achievements = create(player.getUid());
        }
        return achievements;
    }

    public static Achievements create(int uid) {
        var newAchievement =
                Achievements.of()
                        .uid(uid)
                        .achievementList(init())
                        .finishedAchievementNum(0)
                        .takenGoalRewardIdList(Lists.newArrayList())
                        .build();
        newAchievement.save();
        return newAchievement;
    }

    private static Map<Integer, Achievement> init() {
        Map<Integer, Achievement> map = new HashMap<>();
        GameData.getAchievementDataMap().values().stream()
                .filter(AchievementData::isUsed)
                .forEach(
                        a -> {
                            map.put(
                                    a.getId(),
                                    new Achievement(Status.UNFINISHED, a.getId(), a.getProgress(), 0, 0));
                        });
        return map;
    }

    public AchievementControlReturns grant(int achievementId) {
        var a = this.getAchievement(achievementId);

        if (a == null || this.isFinished(achievementId)) {
            return a == null
                    ? AchievementControlReturns.achievementNotFound()
                    : AchievementControlReturns.alreadyAchieved();
        }

        return this.progress(achievementId, a.getTotalProgress());
    }

    public AchievementControlReturns revoke(int achievementId) {
        var a = this.getAchievement(achievementId);

        if (a == null || !this.isFinished(achievementId)) {
            return a == null
                    ? AchievementControlReturns.achievementNotFound()
                    : AchievementControlReturns.notYetAchieved();
        }

        return this.progress(achievementId, 0);
    }

    public AchievementControlReturns progress(int achievementId, int progress) {
        var a = this.getAchievement(achievementId);
        if (a == null) {
            return AchievementControlReturns.achievementNotFound();
        }

        a.setCurProgress(progress);
        return AchievementControlReturns.success(this.notifyOtherAchievements(a));
    }

    public synchronized void onSuspiciousDishCooked(int count) {
        var updated = new ArrayList<Achievement>();
        for (var data : GameData.getAchievementDataMap().values()) {
            var trigger = data.getTriggerConfig();
            if (!data.isUsed() || trigger == null
                    || trigger.getTriggerType() != WatcherTriggerType.TRIGGER_DO_COOK) {
                continue;
            }

            var params = trigger.getParamList();
            if (params == null || params.length == 0
                    || !SUSPICIOUS_DISH_WATCHER_QUALITY.equals(params[0])) {
                continue;
            }

            var achievement = this.getAchievement(data.getId());
            if (achievement.getStatus() != Status.UNFINISHED) {
                continue;
            }

            achievement.setCurProgress(achievement.getCurProgress()
                    + Math.min(count, achievement.getTotalProgress() - achievement.getCurProgress()));
            this.update(achievement);
            updated.add(achievement);
        }

        if (!updated.isEmpty()) {
            this.computeFinishedAchievementNum();
            this.save();
            this.sendUpdatePacket(updated);
        }
    }

    /**
     * Adds progress to one achievement. Every stage of a staged achievement is tracked on its own
     * (they all progress from the same events), so nothing is copied between stages here.
     */
    public synchronized void addProgress(int achievementId, int add) {
        var a = this.getAchievement(achievementId);
        if (a == null || add <= 0 || a.getStatus() != Status.UNFINISHED) return;
        long next = Math.min((long) a.getTotalProgress(), (long) a.getCurProgress() + add);
        this.setProgressValue(a, (int) next);
    }

    /** Raises one achievement to an absolute progress value (state based triggers). */
    public synchronized void raiseProgress(int achievementId, int value) {
        var a = this.getAchievement(achievementId);
        if (a == null || a.getStatus() != Status.UNFINISHED) return;
        int next = Math.min(a.getTotalProgress(), value);
        if (next <= a.getCurProgress()) return;
        this.setProgressValue(a, next);
    }

    private void setProgressValue(Achievement a, int value) {
        a.setCurProgress(value);
        boolean finished = this.update(a);
        if (finished) this.computeFinishedAchievementNum();
        this.save();
        this.sendUpdatePacket(List.of(a));
    }

    private int notifyOtherAchievements(Achievement a) {
        var changedNum = new AtomicInteger();

        changedNum.addAndGet(this.update(a) ? 1 : 0);

        GameData.getAchievementDataMap().get(a.getId()).getExcludedGroupAchievementIdList().stream()
                .map(this::getAchievement)
                .filter(Objects::nonNull)
                .forEach(
                        other -> {
                            other.setCurProgress(a.getCurProgress());
                            changedNum.addAndGet(this.update(other) ? 1 : 0);
                        });

        this.computeFinishedAchievementNum();
        this.save();
        this.sendUpdatePacket(a);
        return changedNum.intValue();
    }

    private boolean update(Achievement a) {
        if (a.getStatus() == Status.UNFINISHED && a.getCurProgress() >= a.getTotalProgress()) {
            a.setStatus(Status.FINISHED);
            a.setFinishTimestampSec(currentTimeSecs.getAsInt());

            // Call PlayerCompleteAchievementEvent.
            new PlayerCompleteAchievementEvent(this.player, a).call();

            return true;
        } else if (this.isFinished(a.getId()) && a.getCurProgress() < a.getTotalProgress()) {
            a.setStatus(Status.UNFINISHED);
            a.setFinishTimestampSec(0);
            return true;
        }

        return false;
    }

    private void computeFinishedAchievementNum() {
        this.finishedAchievementNum =
                GameData.getAchievementDataMap().values().stream()
                        .filter(a -> this.isFinished(a.getId()))
                        .mapToInt(value -> 1)
                        .sum();
    }

    private void sendUpdatePacket(Achievement achievement) {
        List<Achievement> achievements = Lists.newArrayList(achievement);
        achievements.addAll(
                GameData.getAchievementDataMap()
                        .get(achievement.getId())
                        .getExcludedGroupAchievementIdList()
                        .stream()
                        .map(this::getAchievement)
                        .filter(Objects::nonNull)
                        .toList());

        this.sendUpdatePacket(achievements);
    }

    private void sendUpdatePacket(List<Achievement> achievement) {
        if (this.isPacketSendable()) {
            this.player.sendPacket(new PacketAchievementUpdateNotify(achievement));
        }
    }

    @Nullable public Achievement getAchievement(int achievementId) {
        if (this.isInvalid(achievementId)) {
            return null;
        }

        return this.getAchievementList()
                .computeIfAbsent(
                        achievementId,
                        id -> {
                            return new Achievement(
                                    Status.UNFINISHED,
                                    id,
                                    GameData.getAchievementDataMap().get(id.intValue()).getProgress(),
                                    0,
                                    0);
                        });
    }

    public boolean isInvalid(int achievementId) {
        var data = GameData.getAchievementDataMap().get(achievementId);
        return data == null || data.isDisuse();
    }

    public Status getStatus(int achievementId) {
        return this.getAchievementList().getOrDefault(achievementId, INVALID).getStatus();
    }

    public boolean isFinished(int achievementId) {
        var status = this.getStatus(achievementId);
        return status == Status.FINISHED || status == Status.REWARD_TAKEN;
    }

    public synchronized void takeReward(List<Integer> ids) {
        List<Integer> claimed = new ArrayList<>();
        List<GameItem> rewards = new ArrayList<>();

        for (int id : ids) {
            if (this.isInvalid(id) || !this.isRewardLeft(id)) {
                continue;
            }

            var items = loadRewards(GameData.getAchievementDataMap().get(id).getFinishRewardId());
            if (items.isEmpty()) {
                continue;
            }

            var achievement = this.getAchievement(id);
            achievement.setStatus(Status.REWARD_TAKEN);
            claimed.add(id);
            rewards.addAll(items);
        }

        if (claimed.isEmpty()) {
            var retcode = ids.stream().anyMatch(this::isRewardTaken)
                    ? Retcode.RET_REWARD_HAS_TAKEN : Retcode.RET_FAIL;
            this.player.sendPacket(new PacketTakeAchievementRewardRsp(retcode));
            return;
        }

        this.save();
        this.player.getInventory().addItems(rewards, ActionReason.AchievementReward);
        claimed.forEach(id -> this.sendUpdatePacket(this.getAchievement(id)));
        this.player.sendPacket(
                new PacketTakeAchievementRewardRsp(
                        claimed, rewards.stream().map(GameItem::toItemParam).toList()));
    }

    public synchronized void takeGoalReward(List<Integer> ids) {
        List<Integer> claimed = new ArrayList<>();
        List<GameItem> rewards = new ArrayList<>();

        for (int id : ids) {
            var goal = GameData.getAchievementGoalDataMap().get(id);
            if (goal == null || this.takenGoalRewardIdList.contains(id) || !this.isGoalFinished(id)) {
                continue;
            }

            var items = loadRewards(goal.getFinishRewardId());
            if (items.isEmpty()) {
                continue;
            }

            this.takenGoalRewardIdList.add(id);
            claimed.add(id);
            rewards.addAll(items);
        }

        if (claimed.isEmpty()) {
            var retcode = ids.stream().anyMatch(this.takenGoalRewardIdList::contains)
                    ? Retcode.RET_REWARD_HAS_TAKEN : Retcode.RET_FAIL;
            this.player.sendPacket(new PacketTakeAchievementGoalRewardRsp(retcode));
            return;
        }

        this.save();
        this.player.getInventory().addItems(rewards, ActionReason.AchievementGoalReward);
        this.player.sendPacket(
                new PacketTakeAchievementGoalRewardRsp(
                        claimed, rewards.stream().map(GameItem::toItemParam).toList()));
    }

    private boolean isGoalFinished(int goalId) {
        var achievements = GameData.getAchievementDataMap().values().stream()
                .filter(a -> a.getGoalId() == goalId && a.isUsed())
                .toList();
        return !achievements.isEmpty() && achievements.stream().allMatch(a -> this.isFinished(a.getId()));
    }

    private static List<GameItem> loadRewards(int rewardId) {
        var reward = GameData.getRewardDataMap().get(rewardId);
        if (reward == null) {
            return List.of();
        }

        List<GameItem> items = new ArrayList<>();
        for (var entry : reward.getRewardItemList()) {
            var item = GameData.getItemDataMap().get(entry.getId());
            if (item == null) {
                return List.of();
            }
            items.add(new GameItem(item, entry.getCount()));
        }
        return items;
    }

    public boolean isRewardTaken(int achievementId) {
        return this.getStatus(achievementId) == Status.REWARD_TAKEN;
    }

    public boolean isRewardLeft(int achievementId) {
        return this.getStatus(achievementId) == Status.FINISHED;
    }

    private boolean isPacketSendable() {
        return this.player != null;
    }

    public void save() {
        DatabaseHelper.saveAchievementData(this);
    }

    public void onLogin(Player player) {
        if (this.player == null) {
            this.player = player;
        }

        this.registerNewAchievementsIfExist();
        // Catch up on goals already reached (quests, map unlocks, statues) before listing them.
        AchievementTriggers.refresh(this.player);
        this.player.sendPacket(new PacketAchievementAllDataNotify(this.player));
        AchievementWatchers.sendAll(this.player);
    }

    private void registerNewAchievementsIfExist() {
        GameData.getAchievementDataMap().values().stream()
                .filter(AchievementData::isUsed)
                .filter(a -> !this.achievementList.containsKey(a.getId()))
                .forEach(
                        a -> {
                            Grasscutter.getLogger().trace("Registering a new achievement (id: {})", a.getId());
                            this.achievementList.put(
                                    a.getId(),
                                    new Achievement(Status.UNFINISHED, a.getId(), a.getProgress(), 0, 0));
                        });
        this.save();
    }
}
