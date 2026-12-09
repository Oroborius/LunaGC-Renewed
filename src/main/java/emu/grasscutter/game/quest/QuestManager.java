package emu.grasscutter.game.quest;

import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.inventory.GameItem;
import static emu.grasscutter.GameConstants.DEBUG;
import static emu.grasscutter.config.Configuration.*;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.*;
import emu.grasscutter.data.excels.ChapterData;
import emu.grasscutter.data.excels.quest.QuestData;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.player.*;
import emu.grasscutter.game.quest.enums.*;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.net.proto.GivingRecordOuterClass.GivingRecord;
import emu.grasscutter.server.packet.send.*;
import io.netty.util.concurrent.FastThreadLocalThread;
import it.unimi.dsi.fastutil.ints.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import javax.annotation.Nonnull;
import lombok.*;

public final class QuestManager extends BasePlayerManager {
    @Getter private final Player player;

    @Getter private final Int2ObjectMap<GameMainQuest> mainQuests;
    @Getter private final SharedQuestView sharedQuests;
    @Getter private Int2ObjectMap<int[]> acceptProgressLists;
    @Getter private final List<Integer> loggedQuests;

    private static final int PROLOGUE_MAIN_QUEST_ID = 351;
    /**
     * World quests that begin with hidden steps without any accept condition: Time and Wind, The Chi of
     * Yore, The Yaksha's Wish, Treasure Lost Treasure Found, Share Not Your Treasures, A Land Entombed
     * and the time trials in Liyue. This has to be a list, because thousands of steps of event quests
     * and internal quests look the same in the data.
     */
    private static final Set<Integer> WAITING_WORLD_QUESTS =
            Set.of(20000, 21004, 21005, 21016, 21017, 21020, 21021, 21025, 70121, 71012);

    private long lastHourCheck = 0;
    private long lastDayCheck = 0;
	private static final int BROKEN_HIDDEN_PLOT_QUEST_ID = 7101702;

    public static final ExecutorService eventExecutor =
            new ThreadPoolExecutor(
                    Runtime.getRuntime().availableProcessors(),
                    Math.max(8, Runtime.getRuntime().availableProcessors() * 2),
                    60,
                    TimeUnit.SECONDS,
                    new LinkedBlockingDeque<>(4000),
                    FastThreadLocalThread::new,
                    new ThreadPoolExecutor.CallerRunsPolicy());

    public static long getQuestKey(int mainQuestId) {
        QuestEncryptionKey questEncryptionKey = GameData.getMainQuestEncryptionMap().get(mainQuestId);
        return questEncryptionKey != null ? questEncryptionKey.getEncryptionKey() : 0L;
    }

    public QuestManager(Player player) {
        super(player);

        this.player = player;
        this.sharedQuests = new SharedQuestView(player);
        // Quest events run on the quest event thread while login, commands and packets run on
        // session threads; both change these maps, so they must not be plain hash maps.
        this.mainQuests = Int2ObjectMaps.synchronize(new Int2ObjectOpenHashMap<>());
        this.loggedQuests = new ArrayList<>();
        this.acceptProgressLists = Int2ObjectMaps.synchronize(new Int2ObjectOpenHashMap<>());

        if (DEBUG) {
            this.loggedQuests.addAll(
                    List.of(
                            31101, // Quest which holds talks 30902 and 30904.
                            35001, // Quest which unlocks world border and starts act 2.
                            30901, // Quest which is completed upon finishing all 3 initial dungeons.
                            30903, // Quest which is finished when re-entering scene 3. (home world)
                            30904, // Quest which unlocks the Adventurers' Guild
                            46904, // Quest which is required to be started, but not completed for 31101's talks
                            // to begin.
                            // This quest is related to obtaining your first Anemoculus.

                            35104, // Quest which is required to be finished for 46904 to begin.
                            // This quest requires 31101 not be finished.
                            // This quest should be accepted when the account is created.

                            // These quests currently have bugged triggers.
                            30700, // Quest which is responsible for unlocking Crash Course.
                            30800, // Quest which is responsible for unlocking Sparks Amongst the Pages.
                            47001,
                            47002,
                            47003,
                            47004,
                            2010103,
                            2010144, // Prologue Act 2: Chasing Shadows,
                            2012 // This is the main quest ID for Chapter 2 Act 1.
                            // Used for debugging giving items.
                            ));
        }
    }

    /** Checks if questing can be enabled. */
    public boolean isQuestingEnabled() {
        // Check if scripts are enabled.
        if (!SERVER.game.enableScriptInBigWorld) {
            Grasscutter.getLogger().warn("Questing is disabled without scripts enabled.");
            return false;
        }

        return GAME_OPTIONS.questing.enabled;
    }

    /**
     * Attempts to add the giving action.
     *
     * @param givingId The giving action ID.
     */
    public void addGiveItemAction(int givingId) throws IllegalStateException {
        var progress = this.player.getPlayerProgress();
        var givings = progress.getItemGivings();

        // Check if the action is not present.
        if (!givings.containsKey(givingId)) {
            givings.put(givingId, ItemGiveRecord.resolve(givingId));
            player.save();
        }

        this.sendGivingRecords();
    }

    /**
     * Marks a giving action as completed.
     *
     * @param givingId The giving action ID.
     */
    public void markCompleted(int givingId) {
        var progress = this.player.getPlayerProgress();
        var givings = progress.getItemGivings();

        // Check if the action is already present.
        if (!givings.containsKey(givingId)) {
            throw new IllegalStateException("Giving action " + givingId + " is not active.");
        }

        // Mark the action as finished.
        givings.get(givingId).setFinished(true);
        // Save the givings.
        player.save();

        this.sendGivingRecords();
    }

    /**
     * Attempts to remove the giving action.
     *
     * @param givingId The giving action ID.
     */
    public void removeGivingItemAction(int givingId) {
        var progress = this.player.getPlayerProgress();
        var givings = progress.getItemGivings();

        // Check if the action is already present.
        if (!givings.containsKey(givingId)) {
            throw new IllegalStateException("Giving action " + givingId + " is not active.");
        }

        // Remove the action.
        givings.remove(givingId);
        // Save the givings.
        player.save();

        this.sendGivingRecords();
    }

    /**
     * Handles the player handing items in for an active giving action. Validates the items against
     * the giving data, removes them, finishes the giving record and fires the quest events.
     *
     * @param givingId The giving action ID.
     * @param offered The offered items, as item ID -> count.
     * @return True if the items were accepted.
     */
    public boolean handleGiveItems(int givingId, Map<Integer, Integer> offered) {
        var logger = Grasscutter.getLogger();
        var inventory = this.player.getInventory();
        var givings = this.player.getPlayerProgress().getItemGivings();

        var record = givings.get(givingId);
        if (record == null && givingId == 0) {
            // The request carried no giving ID; fall back to the only open giving action.
            var open = givings.values().stream().filter(r -> !r.isFinished()).toList();
            if (open.size() == 1) {
                record = open.get(0);
                logger.warn(
                        "Giving: request had no giving ID, using the only open giving {}.",
                        record.getGivingId());
                givingId = record.getGivingId();
            }
        }
        if (record == null) {
            logger.warn(
                    "Giving: player {} tried giving {} which is not active (active: {}).",
                    this.player.getUid(),
                    givingId,
                    givings.keySet());
            this.player.sendPacket(new PacketItemGivingRsp(givingId, 0, false));
            return false;
        }

        var data = GameData.getGivingDataMap().get(givingId);
        if (data == null) {
            logger.warn("Giving: no giving data found for {}.", givingId);
            this.player.sendPacket(new PacketItemGivingRsp(givingId, 0, false));
            return false;
        }
        if (record.isFinished()) {
            if (!data.isRepeatable()) {
                logger.info("Giving: {} is already finished and not repeatable; ignoring.", givingId);
                this.player.sendPacket(new PacketItemGivingRsp(givingId, 0, false));
                return false;
            }
            logger.info("Giving: {} is already finished; repeatable, handling it again.", givingId);
        }

        // Resolve which items are taken, and the matched group (0 for exact givings).
        var toRemove = new LinkedHashMap<Integer, Integer>();
        var groupId = 0;
        switch (data.getGivingMethod()) {
            case GIVING_METHOD_EXACT -> {
                // All listed items are required, in the listed amounts.
                data.getExactItems().stream()
                        .filter(item -> item.getItemId() != 0 && item.getCount() > 0)
                        .forEach(item -> toRemove.merge(item.getItemId(), item.getCount(), Integer::sum));
                if (!offered.isEmpty() && !offered.equals(toRemove)) {
                    logger.info(
                            "Giving: {} offered {} but the exact giving requires {}.",
                            givingId,
                            offered,
                            toRemove);
                }
            }
            case GIVING_METHOD_GROUP, GIVING_METHOD_VAGUE_GROUP -> {
                // An offered item must belong to one of the giving groups.
                var groupData = GameData.getGivingGroupDataMap();
                for (var id : data.getGivingGroupIds()) {
                    var group = groupData.get((int) id);
                    if (group == null || group.getItemIds() == null) continue;

                    var matched = new LinkedHashMap<Integer, Integer>();
                    offered.forEach(
                            (itemId, count) -> {
                                if (group.getItemIds().contains(itemId)) matched.put(itemId, count);
                            });
                    if (!matched.isEmpty()) {
                        toRemove.putAll(matched);
                        groupId = group.getId();
                        break;
                    }
                }
            }
            default -> {
                logger.warn(
                        "Giving: method {} of giving {} is not supported.", data.getGivingMethod(), givingId);
                this.player.sendPacket(new PacketItemGivingRsp(givingId, 0, false));
                return false;
            }
        }

        // Check the player actually has everything that is taken.
        var missing =
                toRemove.entrySet().stream()
                        .filter(e -> !inventory.hasItem(e.getKey(), e.getValue()))
                        .map(Map.Entry::getKey)
                        .toList();
        if (toRemove.isEmpty() || !missing.isEmpty()) {
            logger.info(
                    "Giving: {} ({}) rejected for player {}: offered {}, missing {}.",
                    givingId,
                    data.getGivingMethod(),
                    this.player.getUid(),
                    offered,
                    toRemove.isEmpty() ? "a matching item" : missing);
            this.player.sendPacket(new PacketItemGivingRsp(givingId, 0, false));
            return false;
        }

        // Take the items if the giving specifies.
        if (data.isRemoveItem()) {
            toRemove.forEach((itemId, count) -> inventory.removeItemById(itemId, count));
        }

        // Update the giving record.
        var givenItems = record.getGivenItems() == null
                ? new HashMap<Integer, Integer>()
                : new HashMap<>(record.getGivenItems());
        toRemove.forEach((itemId, count) -> givenItems.merge(itemId, count, Integer::sum));
        record.setGivenItems(givenItems);
        if (groupId != 0) record.setLastGroupId(groupId);

        logger.info(
                "Giving: {} ({}) accepted for player {}: gave {}{}, group {}.",
                givingId,
                data.getGivingMethod(),
                this.player.getUid(),
                toRemove,
                data.isRemoveItem() ? "" : " (kept)",
                groupId);

        // Respond, then mark the record finished (saves and sends the giving records).
        this.player.sendPacket(new PacketItemGivingRsp(givingId, groupId, true));
        this.markCompleted(givingId);

        // Progress the quests waiting on this giving.
        this.queueEvent(QuestContent.QUEST_CONTENT_FINISH_ITEM_GIVING, givingId, groupId);
        this.queueEvent(QuestCond.QUEST_COND_ITEM_GIVING_FINISHED, givingId, groupId);
        return true;
    }

    /**
     * @return Serialized giving records to be used in a packet.
     */
    public Collection<GivingRecord> getGivingRecords() {
        return this.getPlayer().getPlayerProgress().getItemGivings().values().stream()
                .map(ItemGiveRecord::toProto)
                .toList();
    }

    /**
     * Attempts to start the bargain.
     *
     * @param bargainId The bargain ID.
     */
    public void startBargain(int bargainId) {
        var progress = this.player.getPlayerProgress();
        var bargains = progress.getBargains();

        // Check if the bargain is already present.
        if (bargains.containsKey(bargainId)) {
            throw new IllegalStateException("Bargain " + bargainId + " is already active.");
        }

        // Add the action.
        var bargain = BargainRecord.resolve(bargainId);
        bargains.put(bargainId, bargain);
        // Save the bargains.
        this.player.save();

        // Send the player the start packet.
        this.player.sendPacket(new PacketBargainStartNotify(bargain));
    }

    /**
     * Attempts to stop the bargain.
     *
     * @param bargainId The bargain ID.
     */
    public void stopBargain(int bargainId) {
        var progress = this.player.getPlayerProgress();
        var bargains = progress.getBargains();

        // Check if the bargain is already present.
        if (!bargains.containsKey(bargainId)) {
            throw new IllegalStateException("Bargain " + bargainId + " is not active.");
        }

        // Remove the action.
        bargains.remove(bargainId);
        // Save the bargains.
        this.player.save();

        // Send the player the stop packet.
        this.player.sendPacket(new PacketBargainTerminateNotify(bargainId));
    }

    /** Sends the giving records to the player. */
    public void sendGivingRecords() {
        // Send the record to the player.
        this.player.sendPacket(new PacketGivingRecordNotify(this.getGivingRecords()));
    }

    private static final int MONDSTADT_EXPLORATION_QUEST = 35001;
    private static final int TEMPLE_DEBRIEF = 30904;
    private static final int HIDDEN_TEARS_START = 38101;

    private void reconcileMondstadtExploration() {
        if (!this.isQuestingEnabled()) {
            return;
        }
        var exploration = this.getQuestById(MONDSTADT_EXPLORATION_QUEST);
        if (exploration != null && exploration.getState() == QuestState.QUEST_STATE_FINISHED) {
            return;
        }
        var debrief = this.getQuestById(TEMPLE_DEBRIEF);
        var hiddenTears = this.getQuestById(HIDDEN_TEARS_START);
        if ((debrief != null && debrief.getState() == QuestState.QUEST_STATE_FINISHED)
                || (hiddenTears != null && (hiddenTears.getState() == QuestState.QUEST_STATE_UNFINISHED
                        || hiddenTears.getState() == QuestState.QUEST_STATE_FINISHED))) {
            this.finishQuest(MONDSTADT_EXPLORATION_QUEST, false);
        }
    }

    public void onLogin() {
        if (this.isQuestingEnabled()) {
            // If this is a brand new account with no quests, initialize the prologue
            if (this.getMainQuests().isEmpty()) {
                this.startMainQuest(PROLOGUE_MAIN_QUEST_ID);
            }
            this.reconcileMondstadtExploration();
            this.enableQuests();
            this.sendGivingRecords();
        }

        this.finishTalkStartedSteps();
        QuestItemGrants.repair(this.player);

        var recovery = this.player.getStuckRecovery();
        recovery.beforeQuestRewinds(this.player);

        List<GameMainQuest> activeQuests = getActiveMainQuests();
        for (GameMainQuest quest : activeQuests) {
            List<Position> rewindPos = isOnlyWaiting(quest)
                    ? null
                    : quest.rewind(
                            quest.getParentQuestId() == PROLOGUE_MAIN_QUEST_ID,
                            // A rewind must not undo a stuck player's move.
                            pos -> recovery.skipQuestRewind(this.player.getSceneId(), quest, pos));

            if (rewindPos != null) {
                getPlayer().getPosition().set(rewindPos.get(0));
                getPlayer().getRotation().set(rewindPos.get(1));
            }

            quest.checkProgress();

            // Steps waiting for the player to reach a spot need their scene region again.
            quest.getChildQuests().values().stream()
                    .filter(sub -> sub.getState() == QuestState.QUEST_STATE_UNFINISHED)
                    .forEach(GameQuest::registerTriggerRegions);
        }

        var brokenPlotQuest =
                this.getQuestById(
                        BROKEN_HIDDEN_PLOT_QUEST_ID);

        if (brokenPlotQuest != null
                && brokenPlotQuest.getState()
                        == QuestState.QUEST_STATE_UNFINISHED) {

            Grasscutter.getLogger()
                    .warn(
                            "Auto-finishing broken hidden plot quest {} for uid {}",
                            BROKEN_HIDDEN_PLOT_QUEST_ID,
                            this.player.getUid());

            brokenPlotQuest.finish();
        }
        
        if (this.player.getActivityManager() != null)
            this.player.getActivityManager().triggerActivityConditions();
    }

    public void onTick() {
        var world = this.getPlayer().getWorld();
        if (world == null) return;

        this.checkTimeVars();
        // trigger game time tick for quests
        this.queueEvent(QuestContent.QUEST_CONTENT_GAME_TIME_TICK);

        // "Leave the area" conditions are position based: re-check them at most once a second.
        long now = System.currentTimeMillis();
        var scene = this.getPlayer().getScene();
        if (scene != null && now >= this.nextRangeCheckTime) {
            this.nextRangeCheckTime = now + 1000;
            this.queueEvent(QuestContent.QUEST_CONTENT_LEAVE_SCENE_RANGE, scene.getId());
            eventExecutor.submit(this::checkQuestRegions);
        }
    }

    /**
     * "Reach the spot" steps finish as soon as the player stands in their region, also when the
     * player was already inside (teleported in, or standing there when the step started) or the
     * region's group is not streamed in around the player.
     */
    private void checkQuestRegions() {
        try {
            var scene = this.getPlayer().getScene();
            if (scene == null) return;
            var position = this.getPlayer().getPosition();
            this.forEachActiveQuest(
                    quest -> {
                        if (quest.getState() != QuestState.QUEST_STATE_UNFINISHED) return;
                        for (var region : quest.getEnterRegions(scene.getId())) {
                            boolean inside = region.contains(position);
                            Grasscutter.getLogger()
                                    .debug(
                                            "Quest region check uid={} quest={} region={}/{} at {} player {} inside={}",
                                            this.getPlayer().getUid(),
                                            quest.getSubQuestId(),
                                            region.getGroupId(),
                                            region.config_id,
                                            region.pos,
                                            position,
                                            inside);
                            if (inside) this.getPlayer().onEnterRegion(region);
                        }
                    });
            this.sharedQuests.checkRegions();
        } catch (Exception e) {
            Grasscutter.getLogger().debug("Quest region check failed", e);
        }
    }

    private transient long nextRangeCheckTime;

    private void checkTimeVars() {
        val currentDays = player.getWorld().getTotalGameTimeDays();
        val currentHours = player.getWorld().getTotalGameTimeHours();
        boolean checkDays = currentDays != lastDayCheck;
        boolean checkHours = currentHours != lastHourCheck;

        if (!checkDays && !checkHours) {
            return;
        }

        this.lastDayCheck = currentDays;
        this.lastHourCheck = currentHours;

        player
                .getActiveQuestTimers()
                .forEach(
                        mainQuestId -> {
                            if (checkHours) {
                                this.queueEvent(QuestCond.QUEST_COND_TIME_VAR_GT_EQ, mainQuestId);
                                this.queueEvent(QuestContent.QUEST_CONTENT_TIME_VAR_GT_EQ, mainQuestId);
                            }
                            if (checkDays) {
                                this.queueEvent(QuestCond.QUEST_COND_TIME_VAR_PASS_DAY, mainQuestId);
                                this.queueEvent(QuestContent.QUEST_CONTENT_TIME_VAR_PASS_DAY, mainQuestId);
                            }
                        });
    }

    private List<GameMainQuest> addMultMainQuests(Set<Integer> mainQuestIds) {
        List<GameMainQuest> newQuests = new ArrayList<>();
        for (Integer id : mainQuestIds) {
            getMainQuests().put(id.intValue(), new GameMainQuest(this.player, id));
            getMainQuestById(id).save();
            newQuests.add(getMainQuestById(id));
        }
        return newQuests;
    }

    public void enableQuests() {
        int rank = this.getPlayer().getLevel();
        for (int threshold = 1; threshold <= rank; threshold++) {
            this.triggerEvent(QuestCond.QUEST_COND_PLAYER_LEVEL_EQUAL_GREATER, null, threshold);
        }
        // Ascension prerequisites are both accepted and completed by reaching a rank.
        this.triggerEvent(QuestContent.QUEST_CONTENT_PLAYER_LEVEL_UP, "", rank);
        this.retryChapterStarts(rank);
        this.startWaitingWorldQuests();
    }

    /**
     * Starts the first steps of {@link #WAITING_WORLD_QUESTS}. They wait from the start for the player to
     * talk to someone or find something.
     */
    private void startWaitingWorldQuests() {
        var steps =
                GameData.getQuestDataByConditions(QuestCond.QUEST_COND_NONE, 0, null);
        if (steps == null || !this.isQuestingEnabled()) return;
        for (var step : List.copyOf(steps)) {
            if (!isWaitingWorldQuestStep(step) || this.wasSubQuestStarted(step)) continue;
            var mainQuest = this.getMainQuestById(step.getMainId());
            if (mainQuest != null && mainQuest.getState() == ParentQuestState.PARENT_QUEST_STATE_FINISHED) {
                continue;
            }
            try {
                this.addQuest(step);
            } catch (RuntimeException e) {
                Grasscutter.getLogger().error("Failed to start world quest step {}", step.getSubId(), e);
            }
        }
    }

    private static boolean isWaitingWorldQuestStep(QuestData step) {
        return WAITING_WORLD_QUESTS.contains(step.getMainId())
                && (step.getAcceptCond() == null || step.getAcceptCond().isEmpty());
    }

    /** Whether nothing happened in this quest yet, so there is nothing to rewind at login. */
    public static boolean isOnlyWaiting(GameMainQuest mainQuest) {
        return mainQuest.getChildQuests().values().stream()
                .filter(q -> q.getState() != QuestState.QUEST_STATE_UNSTARTED)
                .allMatch(
                        q ->
                                q.getState() == QuestState.QUEST_STATE_UNFINISHED
                                        && q.getQuestData() != null
                                        && isWaitingWorldQuestStep(q.getQuestData()));
    }

    /**
     * A chapter (Archon/Story quest act) cannot start before the player reaches the chapter's
     * Adventure Rank. Its first step is held back until then.
     */
    public boolean isLockedByChapterLevel(QuestData questData) {
        if (questData == null) return false;
        var chapter = ChapterData.getBeginQuestChapterMap().get(questData.getId());
        return chapter != null
                && chapter.getNeedPlayerLevel() > 0
                && this.getPlayer().getLevel() < chapter.getNeedPlayerLevel();
    }

    /** Re-checks chapter starts that were held back by the rank requirement. */
    private void retryChapterStarts(int rank) {
        for (var chapter : ChapterData.getBeginQuestChapterMap().values()) {
            if (chapter.getNeedPlayerLevel() <= 0 || chapter.getNeedPlayerLevel() > rank) continue;
            var questData = GameData.getQuestDataMap().get(chapter.getBeginQuestId());
            if (questData == null || this.wasSubQuestStarted(questData)) continue;
            // Evaluate only this step's own accept conditions.
            var conditions = questData.getAcceptCond();
            if (conditions == null || conditions.isEmpty()) continue;
            var questSystem = this.getPlayer().getServer().getQuestSystem();
            int[] results = new int[conditions.size()];
            for (int i = 0; i < conditions.size(); i++) {
                var cond = conditions.get(i);
                if (cond.getType() == null || cond.getParam() == null || cond.getParam().length == 0) continue;
                results[i] =
                        questSystem.triggerCondition(this.getPlayer(), questData, cond, cond.getParamStr(), cond.getParam())
                                ? 1
                                : 0;
            }
            if (LogicType.calculate(questData.getAcceptCondComb(), results)) {
                this.addQuest(questData);
            }
        }
    }

    public void onAdventureRankChanged() {
        eventExecutor.submit(this::enableQuests);
    }

    /**
     * Returns the default value of a global variable.
     *
     * @param variable The variable ID.
     * @return The default value.
     */
    public int getGlobalVarDefault(int variable) {
        var questGlobalVarData = GameData.getQuestGlobalVarDataMap().get(variable);
        return questGlobalVarData != null ? questGlobalVarData.getDefaultValue() : 0;
    }

    /*
     * Looking through mainQuests 72201-72208 and 72174, we can infer that a questGlobalVar's default value is 0
     */
    public Integer getQuestGlobalVarValue(Integer variable) {
        return getPlayer()
                .getQuestGlobalVariables()
                .computeIfAbsent(variable, k -> this.getGlobalVarDefault(variable));
    }

    public void setQuestGlobalVarValue(int variable, int setVal) {
        var prevVal = this.getPlayer().getQuestGlobalVariables().put(variable, setVal);
        if (prevVal == null) {
            prevVal = this.getGlobalVarDefault(variable);
        }
        var newVal = this.getQuestGlobalVarValue(variable);

        Grasscutter.getLogger()
                .debug("Changed questGlobalVar {} value from {} to {}", variable, prevVal, newVal);
        this.triggerQuestGlobalVarAction(variable, setVal);
    }

    public void incQuestGlobalVarValue(int variable, int inc) {
        var prevVal = getQuestGlobalVarValue(variable);
        var newVal = getPlayer().getQuestGlobalVariables().compute(variable, (k, v) -> prevVal + inc);

        Grasscutter.getLogger()
                .debug("Incremented questGlobalVar {} value from {} to {}", variable, prevVal, newVal);
        this.triggerQuestGlobalVarAction(variable, newVal);
    }

    // In MainQuest 998, dec is passed as a positive integer
    public void decQuestGlobalVarValue(int variable, int dec) {
        var prevVal = getQuestGlobalVarValue(variable);
        this.getPlayer().getQuestGlobalVariables().put(variable, prevVal - dec);
        var newVal = getQuestGlobalVarValue(variable);

        Grasscutter.getLogger()
                .debug("Decremented questGlobalVar {} value from {} to {}", variable, prevVal, newVal);
        this.triggerQuestGlobalVarAction(variable, newVal);
    }

    public void triggerQuestGlobalVarAction(int variable, int value) {
        this.queueEvent(QuestCond.QUEST_COND_QUEST_GLOBAL_VAR_EQUAL, variable, value);
        this.queueEvent(QuestCond.QUEST_COND_QUEST_GLOBAL_VAR_GREATER, variable, value);
        this.queueEvent(QuestCond.QUEST_COND_QUEST_GLOBAL_VAR_LESS, variable, value);
        this.getPlayer().sendPacket(new PacketQuestGlobalVarNotify(getPlayer()));
    }

    public GameMainQuest getMainQuestById(int mainQuestId) {
        return getMainQuests().get(mainQuestId);
    }

    public GameMainQuest getMainQuestByTalkId(int talkId) {
        var mainQuestId = GameData.getQuestTalkMap().getOrDefault(talkId, 0);
        return getMainQuestById(mainQuestId);
    }

    public GameQuest getQuestById(int questId) {
        var questConfig = GameData.getQuestDataMap().get(questId);
        if (questConfig == null) {
            return null;
        }

        var mainQuest = getMainQuests().get(questConfig.getMainId());
        if (mainQuest == null) {
            return null;
        }

        return mainQuest.getChildQuests().get(questId);
    }

    public void forEachQuest(Consumer<GameQuest> callback) {
        for (var mainQuest : getMainQuests().values()) {
            for (var quest : mainQuest.getChildQuests().values()) {
                callback.accept(quest);
            }
        }
    }

    public void forEachMainQuest(Consumer<GameMainQuest> callback) {
        for (var mainQuest : getMainQuests().values()) {
            callback.accept(mainQuest);
        }
    }

    // TODO
    public void forEachActiveQuest(Consumer<GameQuest> callback) {
        List<GameMainQuest> snapshot;
        synchronized (this.mainQuests) {
            snapshot = List.copyOf(this.mainQuests.values());
        }
        for (var mainQuest : snapshot) {
            for (var quest : mainQuest.getChildQuests().values()) {
                if (quest.getState() != QuestState.QUEST_STATE_FINISHED) {
                    callback.accept(quest);
                }
            }
        }
    }

    public GameMainQuest addMainQuest(QuestData questConfig) {
        var mainQuest = new GameMainQuest(getPlayer(), questConfig.getMainId());
        this.getMainQuests().put(mainQuest.getParentQuestId(), mainQuest);
        this.getPlayer().sendPacket(new PacketFinishedParentQuestUpdateNotify(mainQuest));

        return mainQuest;
    }

    public GameQuest addQuest(int questId) {
        var questConfig = GameData.getQuestDataMap().get(questId);
        if (questConfig == null) {
            return null;
        }

        return this.addQuest(questConfig);
    }

    public GameQuest addQuest(@Nonnull QuestData questConfig) {
        // Main quest
        var mainQuest = this.getMainQuestById(questConfig.getMainId());

        // Create main quest if it doesnt exist
        if (mainQuest == null) {
            mainQuest = addMainQuest(questConfig);
        }

        // Sub quest
        var quest = mainQuest.getChildQuestById(questConfig.getSubId());
        if (quest == null) {
            // The step is in the quest table but missing from the main quest's step list (the two
            // resource tables disagree). Create it instead of failing the whole accept pass.
            quest = new GameQuest(mainQuest, questConfig);
            mainQuest.getChildQuests().put(questConfig.getSubId(), quest);
        }
        // Forcefully start
        quest.start();
        // Check conditions.
        this.checkQuestAlreadyFulfilled(quest);
        if (questConfig.getSubId() == HIDDEN_TEARS_START) {
            this.reconcileMondstadtExploration();
        }

        return quest;
    }

    public boolean startMainQuest(int mainQuestId) {
        var mainQuestData = GameData.getMainQuestDataMap().get(mainQuestId);

        if (mainQuestData == null) {
            return false;
        }

        var opt = Arrays.stream(mainQuestData.getSubQuests())
                .min(Comparator.comparingInt(QuestData::getOrder))
                .map(QuestData::getSubId);

        if (opt.isPresent()) {
            return this.addQuest(opt.get()) != null;
        } else {
            var mainQuest = this.getMainQuestById(mainQuestId);
            if (mainQuest == null) {
                mainQuest = new GameMainQuest(this.getPlayer(), mainQuestId);
                this.getMainQuests().put(mainQuestId, mainQuest);
                this.getPlayer().sendPacket(new PacketFinishedParentQuestUpdateNotify(mainQuest));
            }
            return true;
        }
    }

    public boolean finishQuest(int questId, boolean decideChildren) {
        var quest = this.getQuestById(questId);
        if (quest == null) {
            quest = this.addQuest(questId);
            if (quest == null) return false;
        }
        quest.finish();
        return true;
    }

    public boolean finishMainQuest(int mainQuestId, boolean decideChildren) {
        var mainQuest = this.getMainQuestById(mainQuestId);
        if (mainQuest == null) {
            var mainQuestData = GameData.getMainQuestDataMap().get(mainQuestId);
            if (mainQuestData == null) return false;
            mainQuest = new GameMainQuest(this.getPlayer(), mainQuestId);
            this.getMainQuests().put(mainQuestId, mainQuest);
        }
        if (decideChildren) {
            for (var child : mainQuest.getChildQuests().values()) {
                if (child.getState() != QuestState.QUEST_STATE_FINISHED) {
                    child.finish();
                }
            }
        }
        mainQuest.finish();
        return true;
    }

    /** Whether this player is in a Co-Op world on a server with Seamless Co-Op on. */
    public boolean isCoopQuesting() {
        var world = this.getPlayer().getWorld();
        return world != null
                && world.isMultiplayer()
                && GAME_OPTIONS.questing.coop
                && this.isQuestingEnabled();
    }

    /** With Seamless Co-Op on: the other players in this player's Co-Op world. */
    public List<Player> getCoopPartners() {
        if (!this.isCoopQuesting()) return List.of();
        return List.copyOf(this.getPlayer().getWorld().getPlayers()).stream()
                .filter(other -> other != this.getPlayer())
                .toList();
    }

    /** Whether loot is shared: Seamless Co-Op with Shared Loot on. */
    public boolean isSharingLoot() {
        return GAME_OPTIONS.questing.sharedLoot && this.isCoopQuesting();
    }

    /** With Shared Loot on: the other players in the scene, who also get what this player loots. */
    public List<Player> getLootPartners() {
        if (!this.isSharingLoot()) return List.of();
        return this.getCoopPartners().stream()
                .filter(other -> other.getScene() == this.getPlayer().getScene())
                .toList();
    }

    /** With Shared Loot on: the others in the scene also get an item this player picked up. */
    public void shareItem(int itemId, int count, ActionReason reason) {
        for (var partner : this.getLootPartners()) {
            partner.getInventory().addItem(new GameItem(itemId, count), reason);
        }
    }

    /**
     * With Seamless Co-Op on: the other players in this player's Co-Op world who have an unfinished
     * step waiting for the given talk or scene.
     */
    public List<Player> getCoopQuestPartners(QuestContent type, int id) {
        return this.getCoopPartners().stream()
                .filter(other -> other.getQuestManager().isWaitingFor(type, id))
                .toList();
    }

    /**
     * With Seamless Co-Op on: finishes the step for everyone in the world who is on it too, however it was
     * finished. This ends by itself, a step that is already finished does nothing.
     */
    void shareFinishedQuest(int subQuestId) {
        for (var partner : this.getCoopPartners()) {
            eventExecutor.submit(
                    () -> {
                        try {
                            var quest = partner.getQuestManager().getQuestById(subQuestId);
                            if (quest != null && quest.getState() == QuestState.QUEST_STATE_UNFINISHED) {
                                quest.finish();
                            }
                        } catch (Exception e) {
                            Grasscutter.getLogger()
                                    .error(
                                            "Failed to share finished quest {} with uid {}",
                                            subQuestId,
                                            partner.getUid(),
                                            e);
                        }
                    });
        }
    }

    /** A quest of this player changed, or who is in the world: updates what players see of each other's quests. */
    public void onQuestsChanged() {
        this.sharedQuests.queueSync();
        this.getCoopPartners()
                .forEach(partner -> partner.getQuestManager().getSharedQuests().queueSync());
    }

    boolean isWaitingForTalk(int talkId) {
        if (this.isWaitingFor(QuestContent.QUEST_CONTENT_COMPLETE_TALK, talkId)) return true;
        var id = String.valueOf(talkId);
        return this.getActiveMainQuests().stream()
                .flatMap(mainQuest -> mainQuest.getActiveQuests().stream())
                .filter(quest -> quest.getQuestData() != null)
                .flatMap(quest -> quest.getQuestData().getFinishCond().stream())
                .anyMatch(
                        cond ->
                                cond.getType() == QuestContent.QUEST_CONTENT_COMPLETE_ANY_TALK
                                        && cond.getParamStr() != null
                                        && List.of(cond.getParamStr().split(",")).contains(id));
    }

    private boolean isWaitingFor(QuestContent type, int id) {
        return this.getActiveMainQuests().stream()
                .flatMap(mainQuest -> mainQuest.getActiveQuests().stream())
                .filter(quest -> quest.getQuestData() != null)
                .flatMap(quest -> quest.getQuestData().getFinishCond().stream())
                .anyMatch(
                        cond ->
                                cond.getType() == type
                                        && cond.getParam() != null
                                        && cond.getParam().length > 0
                                        && cond.getParam()[0] == id);
    }

    public void queueEvent(QuestCond condType, int... params) {
        queueEvent(condType, "", params);
    }

    public void queueEvent(QuestContent condType, int... params) {
        queueEvent(condType, "", params);
    }

    public void queueEvent(QuestContent condType, String paramStr, int... params) {
        eventExecutor.submit(() -> triggerEvent(condType, paramStr, params));
    }

    public void queueEvent(QuestCond condType, String paramStr, int... params) {
        eventExecutor.submit(() -> triggerEvent(condType, paramStr, params));
    }

    public void triggerEvent(QuestCond condType, String paramStr, int... params) {
        Grasscutter.getLogger().trace("Trigger Event {}, {}, {}", condType, paramStr, params);
        var potentialQuests = GameData.getQuestDataByConditions(condType, params[0], paramStr);
        if (potentialQuests == null) {
            return;
        }

        var questSystem = getPlayer().getServer().getQuestSystem();
        var owner = getPlayer();

        potentialQuests.forEach(
                questData -> {
                    if (this.wasSubQuestStarted(questData)) {
                        return;
                    }
                    val acceptCond = questData.getAcceptCond();
                    acceptProgressLists.putIfAbsent(questData.getId(), new int[acceptCond.size()]);
                    for (int i = 0; i < acceptCond.size(); i++) {
                        val condition = acceptCond.get(i);
                        var type = condition.getType();
                        if (type == condType || type == QuestCond.QUEST_COND_PLAYER_LEVEL_EQUAL_GREATER
                                || type == QuestCond.QUEST_COND_STATE_EQUAL
                                || type == QuestCond.QUEST_COND_STATE_NOT_EQUAL) {
                            boolean result =
                                    questSystem.triggerCondition(owner, questData, condition, paramStr, params);
                            acceptProgressLists.get(questData.getId())[i] = result ? 1 : 0;
                        }
                    }

                    boolean shouldAccept =
                            LogicType.calculate(
                                    questData.getAcceptCondComb(), acceptProgressLists.get(questData.getId()));
                    if (this.loggedQuests.contains(questData.getId())) {
                        Grasscutter.getLogger()
                                .debug(
                                        ">>> Quest {} will be {} as a result of event trigger {} ({}, {}).",
                                        questData.getId(),
                                        shouldAccept ? "accepted" : "not accepted",
                                        condType.name(),
                                        paramStr,
                                        Arrays.stream(params)
                                                .mapToObj(String::valueOf)
                                                .collect(Collectors.joining(", ")));
                        for (var i = 0; i < acceptCond.size(); i++) {
                            var condition = acceptCond.get(i);
                            Grasscutter.getLogger()
                                    .debug(
                                            "^ Condition {} has params {} with result {}.",
                                            condition.getType().name(),
                                            Arrays.stream(condition.getParam())
                                                    .filter(value -> value > 0)
                                                    .mapToObj(String::valueOf)
                                                    .collect(Collectors.joining(", ")),
                                            acceptProgressLists.get(questData.getId())[i] == 1 ? "success" : "failure");
                        }
                    }

                    if (shouldAccept && this.isLockedByChapterLevel(questData)) {
                        // The chapter's Adventure Rank requirement is not met yet: the quest stays
                        // listed with its rank requirement and resumes once the rank is reached.
                        shouldAccept = false;
                    }

                    if (shouldAccept) {
                        // One step failing to start must not stop its siblings from being accepted.
                        try {
                            owner.getQuestManager().addQuest(questData);
                            Grasscutter.getLogger().debug("Added quest {}", questData.getSubId());
                            if (condType == QuestCond.QUEST_COND_COMPLETE_TALK) {
                                this.finishWithStartingTalk(questData, params[0]);
                            }
                        } catch (RuntimeException e) {
                            Grasscutter.getLogger()
                                    .error("Failed to start quest {}", questData.getSubId(), e);
                        }
                    }
                });
    }

    /**
     * Some steps are started and finished by the same talk, such as an NPC handing over a gift. The
     * talk's "completed" event can run before the step exists, so count the talk for it here.
     */
    private void finishWithStartingTalk(QuestData step, int talkId) {
        if (step.getFinishCond().stream()
                .noneMatch(
                        c ->
                                c.getType() == QuestContent.QUEST_CONTENT_COMPLETE_TALK
                                        && c.getParam()[0] == talkId)) {
            return;
        }
        var mainQuest = this.getMainQuestById(step.getMainId());
        this.getPlayer().getTalkManager().saveTalkToQuest(talkId, step.getMainId());
        mainQuest.tryFinishSubQuests(QuestContent.QUEST_CONTENT_COMPLETE_TALK, "", talkId);
    }

    /** Finishes steps saved as unfinished although the talk that started them also completes them. */
    private void finishTalkStartedSteps() {
        for (var mainQuest : this.getActiveMainQuests()) {
            for (var quest : List.copyOf(mainQuest.getChildQuests().values())) {
                if (quest.getState() == QuestState.QUEST_STATE_UNFINISHED
                        && isStartedAndFinishedByOneTalk(quest.getQuestData())) {
                    quest.finish();
                }
            }
        }
    }

    private static boolean isStartedAndFinishedByOneTalk(QuestData step) {
        var accept = step.getAcceptCond();
        var finish = step.getFinishCond();
        if (accept == null || accept.isEmpty() || finish == null || finish.isEmpty()) return false;

        int talkId = accept.get(0).getParam()[0];
        return accept.stream()
                        .allMatch(
                                c ->
                                        c.getType() == QuestCond.QUEST_COND_COMPLETE_TALK
                                                && c.getParam()[0] == talkId)
                && finish.stream()
                        .allMatch(
                                c ->
                                        c.getType() == QuestContent.QUEST_CONTENT_COMPLETE_TALK
                                                && c.getParam()[0] == talkId);
    }

    public boolean wasSubQuestStarted(QuestData questData) {
        var quest = getQuestById(questData.getId());
        if (quest == null) return false;

        return quest.state != QuestState.QUEST_STATE_UNSTARTED;
    }

    public void triggerEvent(QuestContent condType, String paramStr, int... params) {
        if (params.length > 0 && this.isQuestingEnabled()) {
            if (condType == QuestContent.QUEST_CONTENT_COMPLETE_TALK
                    && (params[0] == 30902 || params[0] == TEMPLE_DEBRIEF)
                    && this.getQuestById(MONDSTADT_EXPLORATION_QUEST) == null) {
                this.addQuest(MONDSTADT_EXPLORATION_QUEST);
            } else if (condType == QuestContent.QUEST_CONTENT_FINISH_PLOT && params[0] == TEMPLE_DEBRIEF) {
                this.reconcileMondstadtExploration();
            }
        }
        Grasscutter.getLogger().trace("Trigger Event {}, {}, {}", condType, paramStr, params);

        List<GameMainQuest> checkMainQuests =
                this.getMainQuests().values().stream()
                        .filter(i -> i.getState() != ParentQuestState.PARENT_QUEST_STATE_FINISHED)
                        .toList();
        for (GameMainQuest mainQuest : checkMainQuests) {
            mainQuest.tryFailSubQuests(condType, paramStr, params);
            mainQuest.tryFinishSubQuests(condType, paramStr, params);
        }
    }

    /**
     * TODO maybe trigger them delayed to allow basic communication finish first TODO move content
     * checks to use static informations where possible to allow direct already fulfilled checking
     *
     * @param quest The ID of the quest.
     */
    public void checkQuestAlreadyFulfilled(GameQuest quest) {
        Grasscutter.getThreadPool()
                .submit(
                        () -> {
                            for (var condition : quest.getQuestData().getFinishCond()) {
                                switch (condition.getType()) {
                                    case QUEST_CONTENT_OBTAIN_ITEM, QUEST_CONTENT_ITEM_LESS_THAN -> {
                                        // check if we already own enough of the item
                                        var item = getPlayer().getInventory().getItemByGuid(condition.getParam()[0]);
                                        queueEvent(
                                                condition.getType(),
                                                condition.getParam()[0],
                                                item != null ? item.getCount() : 0);
                                    }
                                    case QUEST_CONTENT_UNLOCK_TRANS_POINT -> {
                                        var scenePoints =
                                                getPlayer().getUnlockedScenePoints().get(condition.getParam()[0]);
                                        if (scenePoints != null && scenePoints.contains(condition.getParam()[1])) {
                                            queueEvent(
                                                    condition.getType(), condition.getParam()[0], condition.getParam()[1]);
                                        }
                                    }
                                    case QUEST_CONTENT_UNLOCK_AREA -> {
                                        var sceneAreas =
                                                getPlayer().getUnlockedSceneAreas().get(condition.getParam()[0]);
                                        if (sceneAreas != null && sceneAreas.contains(condition.getParam()[1])) {
                                            queueEvent(
                                                    condition.getType(), condition.getParam()[0], condition.getParam()[1]);
                                        }
                                    }
                                    case QUEST_CONTENT_PLAYER_LEVEL_UP -> queueEvent(
                                            condition.getType(), player.getLevel());
                                    case QUEST_CONTENT_CITY_LEVEL_UP -> {
                                        // statue may already be at the required level
                                        var cityInfo = getPlayer().getSotsManager().getCityInfo(condition.getParam()[0]);
                                        if (cityInfo.getLevel() >= condition.getParam()[1]) {
                                            queueEvent(condition.getType(), condition.getParam()[0], cityInfo.getLevel());
                                        }
                                    }
                                }
                            }
                        });
    }

    public List<QuestGroupSuite> getSceneGroupSuite(int sceneId) {
        return getMainQuests().values().stream()
                .filter(i -> i.getState() != ParentQuestState.PARENT_QUEST_STATE_FINISHED)
                .map(GameMainQuest::getQuestGroupSuites)
                .filter(Objects::nonNull)
                .flatMap(Collection::stream)
                .filter(i -> i.getScene() == sceneId)
                .toList();
    }

    public void loadFromDatabase() {
        List<GameMainQuest> quests = DatabaseHelper.getAllQuests(getPlayer());

        for (GameMainQuest mainQuest : quests) {
            boolean cancelAdd = false;
            mainQuest.setOwner(this.getPlayer());

            for (GameQuest quest : mainQuest.getChildQuests().values()) {
                QuestData questConfig = GameData.getQuestDataMap().get(quest.getSubQuestId());

                if (questConfig == null) {
                    // SB-22: never delete saved progress just because the quest data does not know
                    // this quest (it used to - and while the server was still loading, that wiped
                    // every quest of a player who logged in too early). Skip it and keep it saved.
                    Grasscutter.getLogger()
                            .warn(
                                    "Quest {} of main quest {} (uid {}) has no quest data - skipped, kept in the database",
                                    quest.getSubQuestId(),
                                    mainQuest.getParentQuestId(),
                                    getPlayer().getUid());
                    cancelAdd = true;
                    break;
                }

                quest.setMainQuest(mainQuest);
                quest.setConfig(questConfig);
            }

            if (!cancelAdd) {
                this.getMainQuests().put(mainQuest.getParentQuestId(), mainQuest);
            }
        }
    }

    public List<GameMainQuest> getActiveMainQuests() {
        return getMainQuests().values().stream().filter(p -> !p.isFinished()).toList();
    }

    /**
     * Fetches dungeon IDs for quests which have a dungeon.
     *
     * @param point The associated scene point of the dungeon.
     * @return A list of dungeon IDs, or an empty list if none are found.
     */
    public List<Integer> questsForDungeon(ScenePointEntry point) {
        var pointId = point.getPointData().getId();
        // Get the active quests.
        return this.getActiveMainQuests().stream()
                // Get the sub-quests of the main quest.
                .map(GameMainQuest::getChildQuests)
                // Get the values of the sub-quests map.
                .map(Map::values)
                .map(
                        quests ->
                                quests.stream()
                                        // Get the dungeon IDs of each quest.
                                        .map(GameQuest::getDungeonIds)
                                        .map(
                                                ids ->
                                                        ids.stream()
                                                                // Find entry points which match this dungeon.
                                                                .filter(id -> id.rightInt() == pointId)
                                                                .toList())
                                        .map(
                                                ids ->
                                                        ids.stream()
                                                                // Of the remaining dungeons, find the ID of the quest dungeon.
                                                                .map(IntIntImmutablePair::leftInt)
                                                                .toList())
                                        .flatMap(Collection::stream)
                                        .toList())
                .flatMap(Collection::stream)
                .toList();
    }
}
