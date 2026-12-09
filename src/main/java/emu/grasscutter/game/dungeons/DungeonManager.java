package emu.grasscutter.game.dungeons;

import java.util.concurrent.atomic.AtomicInteger;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.dungeon.*;
import emu.grasscutter.game.activity.trialavatar.TrialAvatarActivityHandler;
import emu.grasscutter.game.dungeons.dungeon_results.BaseDungeonResult;
import emu.grasscutter.game.dungeons.enums.DungeonPassConditionType;
import emu.grasscutter.game.dungeons.enums.DungeonType;
import emu.grasscutter.game.dungeons.fallback.MissingDomainFallbackManager;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.managers.ResinManager;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.*;
import emu.grasscutter.game.quest.enums.*;
import emu.grasscutter.game.world.*;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.data.ScriptArgs;
import emu.grasscutter.server.event.player.PlayerFinishDungeonEvent;
import emu.grasscutter.server.packet.send.*;
import emu.grasscutter.utils.Utils;
import it.unimi.dsi.fastutil.ints.*;
import java.util.*;
import java.util.stream.*;
import javax.annotation.Nullable;
import lombok.*;

/**
 * TODO handle time limits TODO handle respawn points TODO handle team wipes and respawns TODO check
 * monster level and levelConfigMap
 */
public final class DungeonManager {
    @Getter private final Scene scene;
    @Getter private final DungeonData dungeonData;
    @Getter private final DungeonPassConfigData passConfigData;

    @Getter private final int[] finishedConditions;
    private final IntSet rewardedPlayers = new IntOpenHashSet();
    private final Set<Integer> activeDungeonWayPoints = new HashSet<>();
    private boolean ended = false;
    private int newestWayPoint = 0;
    private final AtomicInteger startSceneTime = new AtomicInteger(-1);
    @Setter @Getter private boolean towerDungeon = false;

    DungeonTrialTeam trialTeam = null;

    public DungeonManager(@NonNull Scene scene, @NonNull DungeonData dungeonData) {
        this.scene = scene;
        this.dungeonData = dungeonData;
        if (dungeonData.getPassCond() == 0) {
            this.passConfigData = new DungeonPassConfigData();
            this.passConfigData.setConds(new ArrayList<>());
        } else {
            this.passConfigData = GameData.getDungeonPassConfigDataMap().get(dungeonData.getPassCond());
        }
        this.finishedConditions = new int[this.passConfigData.getConds().size()];
        // Slots using DUNGEON_COND_NONE are unused padding entries in the excel data, not real
        // requirements. Nothing ever fires an event to set them, so leaving them at 0 makes
        // LogicType.calculate(LOGIC_NONE/LOGIC_AND, finishedConditions) permanently fail its
        // allMatch() check even after every real condition has been met. Treat them as
        // vacuously satisfied instead.
        for (int i = 0; i < this.finishedConditions.length; i++) {
            if (this.passConfigData.getConds().get(i).getCondType()
                    == DungeonPassConditionType.DUNGEON_COND_NONE) {
                this.finishedConditions[i] = 1;
            }
        }
    }

    public void triggerEvent(DungeonPassConditionType conditionType, int... params) {
        if (ended) {
            return;
        }
        for (int i = 0; i < passConfigData.getConds().size(); i++) {
            var cond = passConfigData.getConds().get(i);
            if (conditionType == cond.getCondType()) {
                if (getScene().getWorld().getServer().getDungeonSystem().triggerCondition(cond, params)) {
                    finishedConditions[i] = 1;
                }
            }
        }

        if (isFinishedSuccessfully()) {
            // Set ended now because calling EVENT_DUNGEON_SETTLE
            // during finishDungeon() may cause reentrance into
            // this function, leading to double settles.
            ended = true;
            finishDungeon();
        }
    }

    public boolean isFinishedSuccessfully() {
        if (passConfigData.getConds() == null) return false;
        return LogicType.calculate(passConfigData.getLogicType(), finishedConditions);
    }

    public int getLevelForMonster(int id) {
        if (isTowerDungeon() && !scene.getPlayers().isEmpty()) {
            // Tower dungeons have their own level setting in TowerLevelData. Monsters can be built
            // while the scene has no players yet, so fall through to the dungeon level there
            // instead of indexing an empty list.
            return scene.getPlayers().get(0).getTowerManager().getCurrentMonsterLevel();
        } else {
            // TODO should use levelConfigMap? and how?
            return dungeonData.getShowLevel();
        }
    }

    public boolean activateRespawnPoint(int pointId) {
        val respawnPoint = GameData.getScenePointEntryById(scene.getId(), pointId);

        if (respawnPoint == null) {
            Grasscutter.getLogger().warn("trying to activate unknown respawn point {}", pointId);
            return false;
        }

        scene.broadcastPacket(
                new PacketDungeonWayPointNotify(
                        activeDungeonWayPoints.add(pointId), activeDungeonWayPoints));
        newestWayPoint = pointId;

        Grasscutter.getLogger().debug("[unimplemented respawn] activated respawn point {}", pointId);
        return true;
    }

    @Nullable public Position getRespawnLocation() {
        if (newestWayPoint == 0) { // validity is checked before setting it, so if != 0 its always valid
            return null;
        }
        var pointData = GameData.getScenePointEntryById(scene.getId(), newestWayPoint).getPointData();
        return pointData.getTranPos() != null ? pointData.getTranPos() : pointData.getPos();
    }

    public Position getRespawnRotation() {
        if (newestWayPoint == 0) { // validity is checked before setting it, so if != 0 its always valid
            return null;
        }
        val pointData = GameData.getScenePointEntryById(scene.getId(), newestWayPoint).getPointData();
        return pointData.getRot() != null ? pointData.getRot() : null;
    }

    public boolean getStatueDrops(Player player, boolean useCondensed, int groupId) {
        return getStatueDrops(player, useCondensed, 1, groupId);
    }

    public synchronized boolean getStatueDrops(
            Player player, boolean useCondensed, int originalResinBatches, int groupId) {
        return getStatueDrops(player, useCondensed, false, originalResinBatches, groupId);
    }

    public synchronized boolean getStatueDrops(
            Player player,
            boolean useCondensed,
            boolean useFragile,
            int originalResinBatches,
            int groupId) {
        if (!isFinishedSuccessfully()
                || dungeonData.getRewardPreviewData() == null
                || dungeonData.getRewardPreviewData().getPreviewItems().length == 0) {
            return false;
        }

        // Already rewarded
        if (rewardedPlayers.contains(player.getUid())) {
            return false;
        }

        int resinCost = dungeonData.getStatueCostCount() != 0 ? dungeonData.getStatueCostCount() : 20;
        boolean usesOriginalResin = dungeonData.getStatueCostID() == 106;
        if (useCondensed && useFragile) {
            return false;
        }
        if (originalResinBatches < 1 || originalResinBatches > 2
                || ((useCondensed || useFragile || originalResinBatches == 2)
                        && (!usesOriginalResin || resinCost != 20))) {
            return false;
        }

        int rewardCount =
                useFragile
                        ? ResinManager.FRAGILE_RESIN_REWARD_MULTIPLIER
                        : useCondensed
                                ? ResinManager.CONDENSED_RESIN_REWARD_MULTIPLIER
                                : originalResinBatches;
        // Get and roll rewards.
        List<GameItem> rewards;
        if (usesLegacyLostValleyDrops(dungeonData.getId())) {
            rewards = new ArrayList<>(this.rollRewards(rewardCount));
        } else {
            int statueDropId = dungeonData.getStatueDrop();

            int fallbackStatueDropId =
                    MissingDomainFallbackManager.getStatueDropOverride(dungeonData.getId());

            if (fallbackStatueDropId != 0) {
                statueDropId = fallbackStatueDropId;
            }

            rewards =
                    player.getServer()
                            .getDropSystem()
                            .handleDungeonRewardDrop(statueDropId, rewardCount);

            if (rewards.isEmpty()) {
                // Fallback to legacy drop system.
                Grasscutter.getLogger().debug("dungeon drop failed for {}", dungeonData.getId());

                rewards = new ArrayList<>(this.rollRewards(rewardCount));
            }
        }
        rewards = rewards.stream().filter(item -> item.getCount() > 0).toList();
        if (rewards.isEmpty()) {
            return false;
        }
        var resinManager = player.getResinManager();
        boolean paid = useFragile
                ? resinManager.useFragileResin(1)
                : useCondensed
                ? resinManager.useCondensedResin(1)
                : !usesOriginalResin || resinManager.useResin(resinCost * originalResinBatches);
        if (!paid) {
            return false;
        }

        // Add rewards to player and send notification.
        player.getInventory().addItems(rewards, ActionReason.DungeonStatueDrop);
        player.sendPacket(new PacketGadgetAutoPickDropInfoNotify(rewards));

        rewardedPlayers.add(player.getUid());

        scene.getScriptManager().callEvent(new ScriptArgs(groupId, EventType.EVENT_DUNGEON_REWARD_GET));
        return true;
    }
	
    private static boolean usesLegacyLostValleyDrops(int dungeonId) {
        return switch (dungeonId) {
            // The Lost Valley / Domain of Blessing: Machine Nest I-IV
            case 5125, 5126, 5127, 5128 -> true;

            default -> false;
        };
    }

    private List<GameItem> rollRewards(int rewardCount) {
        List<GameItem> rewards = new ArrayList<>();
        int dungeonId = this.dungeonData.getId();
        // If we have specific drop data for this dungeon, we use it.
        if (GameData.getDungeonDropDataMap().containsKey(dungeonId)) {
            List<DungeonDropEntry> dropEntries = GameData.getDungeonDropDataMap().get(dungeonId);

            // Roll for each drop group.
            for (var entry : dropEntries) {
                // Determine the number of drops we get for this entry.
                int start = entry.getCounts().get(0);
                int end = entry.getCounts().get(entry.getCounts().size() - 1);
                var candidateAmounts = IntStream.range(start, end + 1).boxed().collect(Collectors.toList());

                int amount = 0;
                for (int i = 0; i < rewardCount; i++) {
                    amount += Utils.drawRandomListElement(candidateAmounts, entry.getProbabilities());
                }

                // Double rewards in multiply mode, if specified.
                if (entry.isMpDouble() && this.getScene().getPlayerCount() > 1) {
                    amount *= 2;
                }

                // Roll items for this group.
                // Here, we have to handle stacking, or the client will not display results correctly.
                // For now, we use the following logic: If the possible drop item are a list of multiple
                // items,
                // we roll them separately. If not, we stack them. This should work out in practice, at
                // least
                // for the currently existing set of dungeons.
                if (entry.getItems().size() == 1) {
                    rewards.add(new GameItem(entry.getItems().get(0), amount));
                } else {
                    for (int i = 0; i < amount; i++) {
                        // int itemIndex = ThreadLocalRandom.current().nextInt(0, entry.getItems().size());
                        // int itemId = entry.getItems().get(itemIndex);
                        int itemId =
                                Utils.drawRandomListElement(entry.getItems(), entry.getItemProbabilities());
                        rewards.add(new GameItem(itemId, 1));
                    }
                }
            }
        }
        // Otherwise, we fall back to the preview data.
        else {
            Grasscutter.getLogger()
                    .info("No drop data found or dungeon {}, falling back to preview data ...", dungeonId);
            for (ItemParamData param : dungeonData.getRewardPreviewData().getPreviewItems()) {
                rewards.add(new GameItem(param.getId(), Math.max(param.getCount(), 1) * rewardCount));
            }
        }

        return rewards;
    }

    public void applyTrialTeam(Player player) {
        if (getDungeonData() == null) return;

        switch (getDungeonData().getType()) {
                // case DUNGEON_PLOT is handled by quest execs
            case DUNGEON_ACTIVITY -> {
                switch (getDungeonData().getPlayType()) {
                    case DUNGEON_PLAY_TYPE_TRIAL_AVATAR -> {
                        val activityHandler =
                                player
                                        .getActivityManager()
                                        .getActivityHandlerAs(
                                                ActivityType.NEW_ACTIVITY_TRIAL_AVATAR, TrialAvatarActivityHandler.class);
                        activityHandler.ifPresent(
                                trialAvatarActivityHandler ->
                                        this.trialTeam = trialAvatarActivityHandler.getTrialAvatarDungeonTeam());
                    }
                }
            }
            case DUNGEON_ELEMENT_CHALLENGE -> {} // TODO
        }

        if (this.trialTeam != null) {
            player.getTeamManager().addTrialAvatars(trialTeam.trialAvatarIds);
        }
    }

    public void unsetTrialTeam(Player player) {
        // Plot dungeons grant trial avatars through quest actions.
        if (this.trialTeam == null && getDungeonData().getType() != DungeonType.DUNGEON_PLOT) return;

        player.getTeamManager().removeTrialAvatar();
        this.trialTeam = null;
    }

    public int getElapsedTimeSeconds() {
        int start = Math.max(0, this.startSceneTime.get());
        return Math.max(1, (this.scene.getSceneTime() - start) / 1000);
    }

    public void startDungeon() {
        this.startSceneTime.compareAndSet(-1, scene.getSceneTime());
        scene
                .getPlayers()
                .forEach(
                        p -> {
                            p.getQuestManager()
                                    .queueEvent(QuestContent.QUEST_CONTENT_ENTER_DUNGEON, dungeonData.getId());
                            applyTrialTeam(p);
                        });
    }

    public void finishDungeon() {
        this.notifyEndDungeon(true);
        this.endDungeon(BaseDungeonResult.DungeonEndReason.COMPLETED);

        // Call PlayerFinishDungeonEvent.
        new PlayerFinishDungeonEvent(this.getScene().getPlayers(), this.getScene(), this).call();

        // jump players to next dungeon if available
        if (this.dungeonData.getPassJumpDungeon() != 0) {
            for (var player : this.getScene().getPlayers()) {
                player
                        .getServer()
                        .getDungeonSystem()
                        .enterDungeon(player, 0, this.dungeonData.getPassJumpDungeon(), false);
            }
        }
    }

    public void quitDungeon() {
        this.notifyEndDungeon(false);
        this.endDungeon(BaseDungeonResult.DungeonEndReason.QUIT);
    }

    public void failDungeon() {
        this.notifyEndDungeon(false);
        this.endDungeon(BaseDungeonResult.DungeonEndReason.FAILED);
    }

    public void notifyEndDungeon(boolean successfully) {
        scene
                .getPlayers()
                .forEach(
                        p -> {
                            // Trigger the fail and success event.
                            if (successfully) {
                                var dungeonId = this.getDungeonData().getId();
                                p.getPlayerProgress().markDungeonAsComplete(dungeonId);
                            } else {
                                p.getQuestManager()
                                        .queueEvent(QuestContent.QUEST_CONTENT_FAIL_DUNGEON, dungeonData.getId());
                            }

                            // Battle pass trigger
                            if (dungeonData.getType().isCountsToBattlepass() && successfully) {
                                p.getBattlePassManager().triggerMission(WatcherTriggerType.TRIGGER_FINISH_DUNGEON);
                            }
                        });
        var future =
                scene
                        .getScriptManager()
                        .callEvent(new ScriptArgs(0, EventType.EVENT_DUNGEON_SETTLE, successfully ? 1 : 0));
        // Note: There is a possible race condition with calling
        //       EVENT_DUNGEON_SETTLE here asynchronously:
        // 1. EVENT_DUNGEON_SETTLE triggers some Lua-side logic,
        //    which may happen after 2 (below) finishes.
        // 2. Some DungeonSettleListener could be comparing some
        //    Lua variable before its setting in 1 (above) finishes.
        // For safety, ensure all events have finished before returning.
        try {
            future.get();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void endDungeon(BaseDungeonResult.DungeonEndReason endReason) {
        if (scene.getDungeonSettleListeners() != null) {
            scene.getDungeonSettleListeners().forEach(o -> o.onDungeonSettle(this, endReason));
        }
        // SB-11: guard an empty scene instead of throwing IndexOutOfBoundsException.
        if (isTowerDungeon() && !scene.getPlayers().isEmpty()) {
            scene.getPlayers().get(0).getTowerManager().onEnd();
        }
        ended = true;
    }

    public void restartDungeon() {
        this.startSceneTime.set(this.scene.getSceneTime());
        this.scene.setKilledMonsterCount(0);
        this.rewardedPlayers.clear();
        Arrays.fill(finishedConditions, 0);
        this.ended = false;
        this.activeDungeonWayPoints.clear();
    }

    public void cleanUpScene() {
        this.scene.setDungeonManager(null);
        this.scene.setKilledMonsterCount(0);
    }
}