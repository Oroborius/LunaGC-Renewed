package emu.grasscutter.game.player;

import static emu.grasscutter.config.Configuration.GAME_OPTIONS;
import static emu.grasscutter.scripts.constants.EventType.EVENT_UNLOCK_TRANS_POINT;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.ScenePointEntry;
import emu.grasscutter.data.excels.OpenStateData;
import emu.grasscutter.data.excels.OpenStateData.OpenStateCondType;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.quest.enums.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.scripts.data.ScriptArgs;
import emu.grasscutter.server.packet.send.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

// @Entity
public final class PlayerProgressManager extends BasePlayerDataManager {
    /******************************************************************************************************************
     ******************************************************************************************************************
     * OPEN STATES
     ******************************************************************************************************************
     *****************************************************************************************************************/

    private static final int TAISHAN_MANSION_POINT = 131;
    private static final int TAISHAN_MANSION_PUZZLE = 133103015;
    private static final int TAISHAN_MANSION_BYPASS_SUITE = 6;

    private static final int MAP_GUIDE = 24;
    private static final int MONDSTADT_EXPLORATION = 47;
    private static final int GLOBAL_EXPLORATION = 48;
    private static final int SONG_OF_THE_DRAGON_AND_FREEDOM = 396;
    private static final int VOLKODLAK_TUNDRA_WAYPOINT = 1842;
    private static final int OPEN_STATE_TOWER = 42;
    private static final int TOWER_OPEN_LEVEL = 20;

    // Set of open states that are never unlocked, whether they fulfill the conditions or not.
    // (Previously blocked 48 = OPEN_STATE_LIMIT_REGION_GLOBAL, which also gates the co-op UI — so
    // co-op could never unlock client-side for a real player. Un-blacklisted so co-op is reachable.)
    public static final Set<Integer> BLACKLIST_OPEN_STATES = Set.of();

    public static final Set<Integer> IGNORED_OPEN_STATES =
            Set.of(
                    1404 // OPEN_STATE_MENGDE_INFUSEDCRYSTAL, causes quest 'Mine Craft' to be given to the
                    // player at the start of the game.
                    // This should be removed when city reputation is implemented.
                    );
    // Set of open states that are set per default for all accounts. Can be overwritten by an entry in
    // `map`.
    public static final Set<Integer> DEFAULT_OPEN_STATES =
            GameData.getOpenStateList().stream()
                    .filter(
                            s ->
                                    s.isDefaultState() && !s.isAllowClientOpen() // Actual default-opened states.
                                            || ((s.getCond().size() == 1)
                                                    && (s.getCond().get(0).getCondType()
                                                            == OpenStateCondType.OPEN_STATE_COND_PLAYER_LEVEL)
                                                    && (s.getCond().get(0).getParam() == 1))
                                            // All states whose unlock we don't handle correctly yet.
                                            || (s.getCond().stream()
                                                    .anyMatch(
                                                            c ->
                                                                    c.getCondType() == OpenStateCondType.OPEN_STATE_OFFERING_LEVEL
                                                                            || c.getCondType()
                                                                                    == OpenStateCondType.OPEN_STATE_CITY_REPUTATION_LEVEL))
                                            // Always unlock OPEN_STATE_PAIMON, otherwise the player will not have a
                                            // working chat.
                                            || s.getId() == 1)
                    .map(OpenStateData::getId)
                    .filter(s -> !BLACKLIST_OPEN_STATES.contains(s)) // Filter out states in the blacklist.
                    .filter(
                            s ->
                                    !IGNORED_OPEN_STATES.contains(s)) // Filter out states in the default ignore list.
                    .collect(Collectors.toSet());

    public PlayerProgressManager(Player player) {
        super(player);
    }

    /**********
     * Handler for player login.
     **********/
    public void onPlayerLogin() {
        this.restoreTaishanMansionPuzzle();

        // Try unlocking open states on player login. This handles accounts where unlock conditions were
        // already met before certain open state unlocks were implemented.
        this.tryUnlockOpenStates(false);

        // Send notify to the client.
        player.getSession().send(new PacketOpenStateUpdateNotify(this.player));

        // Add statue quests if necessary.
        this.addStatueQuestsOnLogin();

        if (this.hasCompletedPrologue()) {
            this.unlockSnezhnayaEntryWaypoint();
        }

        if (!GAME_OPTIONS.questing.enabled) {
            // Auto-unlock the first statue and map area.
            this.player.getUnlockedScenePoints(3).add(7);
            this.player.getUnlockedSceneAreas(3).add(1);
            // Allow the player to visit all areas.
            this.setOpenState(47, 1, true);
        }
    }

    /** Taishan Mansion's waypoint may only be unlocked by the client once its water puzzle is done. */
    public boolean canClientUnlockPoint(int sceneId, int pointId) {
        if (sceneId != 3 || pointId != TAISHAN_MANSION_POINT) return true;
        var scene = player.getScene();
        if (scene != null && scene.getId() == 3 && scene.getScriptManager() != null) {
            var vars = scene.getScriptManager().getVariables(TAISHAN_MANSION_PUZZLE);
            if (vars != null && vars.containsKey("waterlevel2")) return vars.get("waterlevel2") == 1;
        }
        var puzzle = DatabaseHelper.loadGroupInstance(TAISHAN_MANSION_PUZZLE, player);
        return puzzle != null && puzzle.getCachedVariables().getOrDefault("waterlevel2", 0) == 1;
    }

    private void restoreTaishanMansionPuzzle() {
        var points = player.getUnlockedScenePoints(3);
        if (!points.contains(TAISHAN_MANSION_POINT)) return;

        var puzzle = DatabaseHelper.loadGroupInstance(TAISHAN_MANSION_PUZZLE, player);
        if (puzzle == null || puzzle.getCachedVariables().getOrDefault("waterlevel2", 0) == 0
                && puzzle.getActiveSuiteId() != TAISHAN_MANSION_BYPASS_SUITE) {
            // Unlocked before the water puzzle was ever done: lock it again until it is.
            points.remove(TAISHAN_MANSION_POINT);
            player.save();
            return;
        }
        if (puzzle.getActiveSuiteId() != TAISHAN_MANSION_BYPASS_SUITE
                || puzzle.getCachedVariables().getOrDefault("waterlevel2", 0) != 0) return;

        puzzle.setActiveSuiteId(0);
        puzzle.setTargetSuiteId(0);
        for (int configId : List.of(15004, 15036, 15037, 15038, 15039)) {
            puzzle.getCachedGadgetStates().remove(configId);
        }
        puzzle.save();
        points.remove(TAISHAN_MANSION_POINT);
        player.save();
    }

    /**********
     * Direct getters and setters for open states.
     **********/
    public int getOpenState(int openState) {
        return this.player.getOpenStates().getOrDefault(openState, 0);
    }

    private void setOpenState(int openState, int value, boolean sendNotify) {
        int previousValue = this.player.getOpenStates().getOrDefault(openState, -1 /* non-existent */);

        if (value != previousValue) {
            this.player.getOpenStates().put(openState, value);

            this.player
                    .getQuestManager()
                    .queueEvent(QuestCond.QUEST_COND_OPEN_STATE_EQUAL, openState, value);

            if (sendNotify) {
                player.getSession().send(new PacketOpenStateChangeNotify(openState, value));
            }
        }
    }

    private void setOpenState(int openState, int value) {
        this.setOpenState(openState, value, true);
    }

    /**********
     * Condition checking for setting open states.
     **********/
    public boolean hasCompletedGuildIntroduction() {
        var introduction = this.player.getQuestManager().getMainQuestById(20030);
        return introduction != null && introduction.getState() == ParentQuestState.PARENT_QUEST_STATE_FINISHED;
    }

    private boolean hasCompletedPrologue() {
        var prologue = this.player.getQuestManager().getMainQuestById(SONG_OF_THE_DRAGON_AND_FREEDOM);
        return prologue != null && prologue.getState() == ParentQuestState.PARENT_QUEST_STATE_FINISHED;
    }

    private boolean areConditionsMet(OpenStateData openState) {
        if ((openState.getId() == MONDSTADT_EXPLORATION || openState.getId() == GLOBAL_EXPLORATION)
                && this.hasCompletedPrologue()) {
            return true;
        }

        // Check all conditions and test if at least one of them is violated.
        for (var condition : openState.getCond()) {
            switch (condition.getCondType()) {
                    // For level conditions, check if the player has reached the necessary level.
                case OPEN_STATE_COND_PLAYER_LEVEL -> {
                    if (this.player.getLevel() < condition.getParam()) {
                        return false;
                    }
                }
                case OPEN_STATE_COND_QUEST -> {
                    // check sub quest id for quest finished met requirements
                    var quest = this.player.getQuestManager().getQuestById(condition.getParam());
                    if (quest == null || quest.getState() != QuestState.QUEST_STATE_FINISHED) {
                        return false;
                    }
                }
                case OPEN_STATE_COND_PARENT_QUEST -> {
                    // check main quest id for quest finished met requirements
                    // TODO not sure if its having or finished quest
                    var mainQuest = this.player.getQuestManager().getMainQuestById(condition.getParam());
                    if (mainQuest == null
                            || mainQuest.getState() != ParentQuestState.PARENT_QUEST_STATE_FINISHED) {
                        return false;
                    }
                }
                    // ToDo: Implement.
                case OPEN_STATE_OFFERING_LEVEL, OPEN_STATE_CITY_REPUTATION_LEVEL -> {}
            }
        }

        // Done. If we didn't find any violations, all conditions are met.
        return true;
    }

    /**********
     * Setting open states from the client (via `SetOpenStateReq`).
     **********/
    public void setOpenStateFromClient(int openState, int value) {
        // Get the data for this open state.
        OpenStateData data = GameData.getOpenStateDataMap().get(openState);
        if (data == null) {
            // SB-29: these refusals show up in the client as "Internal Server Error"; log which one.
            Grasscutter.getLogger()
                    .warn("SetOpenStateReq refused: open state {} (value {}) is unknown", openState, value);
            this.player.sendPacket(new PacketSetOpenStateRsp(Retcode.RET_FAIL));
            return;
        }

        // Make sure that this is an open state that the client is allowed to set,
        // and that it doesn't have any further conditions attached.
        if (!data.isAllowClientOpen() || !this.areConditionsMet(data)) {
            Grasscutter.getLogger()
                    .warn(
                            "SetOpenStateReq refused: open state {} (value {}) - client may set it: {}, conditions met: {}",
                            openState,
                            value,
                            data.isAllowClientOpen(),
                            this.areConditionsMet(data));
            this.player.sendPacket(new PacketSetOpenStateRsp(Retcode.RET_FAIL));
            return;
        }

        // Set.
        this.setOpenState(openState, value);
        this.player.sendPacket(new PacketSetOpenStateRsp(openState, value));
    }

    /** This force sets an open state, ignoring all conditions and permissions */
    public void forceSetOpenState(int openState, int value) {
        this.setOpenState(openState, value);
    }

    /**********
     * Triggered unlocking of open states (unlock states whose conditions have been met.)
     **********/
    public void tryUnlockOpenStates(boolean sendNotify) {
        // Get list of open states that are not yet unlocked.
        var lockedStates =
                GameData.getOpenStateList().stream()
                        .filter(s -> this.player.getOpenStates().getOrDefault(s, 0) == 0)
                        .toList();

        // Try unlocking all of them.
        for (var state : lockedStates) {
            // To auto-unlock a state, it has to meet three conditions:
            // * it can not be a state that is unlocked by the client,
            // * it has to meet all its unlock conditions, and
            // * it can not be in the blacklist.
            if (!state.isAllowClientOpen()
                    && this.areConditionsMet(state)
                    && !BLACKLIST_OPEN_STATES.contains(state.getId())
                    && !IGNORED_OPEN_STATES.contains(state.getId())) {
                this.setOpenState(state.getId(), 1, sendNotify);
            }
        }
        if (this.getOpenState(MONDSTADT_EXPLORATION) != 0 && this.getOpenState(MAP_GUIDE) == 0) {
            this.setOpenState(MAP_GUIDE, 1, sendNotify);
        }
        // OPEN_STATE_TOWER (Spiral Abyss) is missing from OpenStateConfigData, so the loop above never
        // unlocks it and the client kept showing the Adventure Rank 20 requirement as unmet.
        if (this.player.getLevel() >= TOWER_OPEN_LEVEL && this.getOpenState(OPEN_STATE_TOWER) == 0) {
            this.setOpenState(OPEN_STATE_TOWER, 1, sendNotify);
        }
    }

    public void tryUnlockOpenStates() {
        this.tryUnlockOpenStates(true);
    }

    /******************************************************************************************************************
     ******************************************************************************************************************
     * MAP AREAS AND POINTS
     ******************************************************************************************************************
     *****************************************************************************************************************/
    private void addStatueQuestsOnLogin() {
        var questManager = this.player.getQuestManager();
        var statueQuest = questManager.getMainQuestById(303);
        if (statueQuest == null) {
            questManager.addQuest(30302);
            statueQuest = questManager.getMainQuestById(303);
            if (statueQuest == null) return;
        }

        // Later statues can have steps in the quest table without a corresponding entry
        // in the parent quest file. Their dialogue still depends on those steps being active.
        var statueStepIds = GameData.getQuestDataMap().values().stream()
                .filter(quest -> quest.getMainId() == 303)
                .mapToInt(quest -> quest.getSubId())
                .sorted()
                .toArray();
        for (int stepId : statueStepIds) {
            var step = statueQuest.getChildQuestById(stepId);
            if (step == null || step.getState() == QuestState.QUEST_STATE_UNSTARTED) {
                questManager.addQuest(stepId);
            }
        }
    }

    public void onMainQuestFinished(int questId) {
        if (questId == SONG_OF_THE_DRAGON_AND_FREEDOM) {
            this.tryUnlockOpenStates();
            this.unlockSnezhnayaEntryWaypoint();
        }
    }

    private void unlockSnezhnayaEntryWaypoint() {
        if (this.unlockTransPoint(3, VOLKODLAK_TUNDRA_WAYPOINT, false)) {
            this.player.save();
        }
    }

    public boolean unlockTransPoint(int sceneId, int pointId, boolean isStatue) {
        ScenePointEntry scenePointEntry = GameData.getScenePointEntryById(sceneId, pointId);
        if (scenePointEntry == null) {
            return false;
        }
        boolean wasForceLocked = this.player.getForceLockedScenePoints(sceneId).remove(pointId);
        if (!this.player.getUnlockedScenePoints(sceneId).add(pointId)) {
            // Already unlocked before: only a quest lock has to be lifted again.
            if (wasForceLocked) {
                this.player.sendPacket(new PacketScenePointUnlockNotify(sceneId, pointId));
                return true;
            }
            return false;
        }

        // Statues of The Seven are recognised from their gadget, whichever path unlocks them.
        var pointData = scenePointEntry.getPointData();
        var gadget = GameData.getGadgetDataMap().get(pointData.getGadgetId());
        if (gadget != null && gadget.getJsonName() != null && gadget.getJsonName().contains("Goddess")) {
            isStatue = true;
        }

        // Give primogems  and Adventure EXP for unlocking.
        this.player.getInventory().addItem(201, 5, ActionReason.UnlockPointReward);
        this.player.getInventory().addItem(102, isStatue ? 50 : 10, ActionReason.UnlockPointReward);

        // this.player.sendPacket(new
        // PacketPlayerPropChangeReasonNotify(this.player.getProperty(PlayerProperty.PROP_PLAYER_EXP),
        // PlayerProperty.PROP_PLAYER_EXP, PropChangeReason.PROP_CHANGE_REASON_PLAYER_ADD_EXP));

        // Fire quest trigger for trans point unlock.
        this.player
                .getQuestManager()
                .queueEvent(QuestContent.QUEST_CONTENT_UNLOCK_TRANS_POINT, sceneId, pointId);
        var scene = this.player.getScene();
        if (scene != null && scene.getId() == sceneId) {
            scene.getScriptManager()
                    .callEvent(new ScriptArgs(0, EVENT_UNLOCK_TRANS_POINT, sceneId, pointId));
        }

        // Send packet.
        this.player.sendPacket(new PacketScenePointUnlockNotify(sceneId, pointId));

        // Activating a statue reveals the map area it stands in.
        if (isStatue
                && pointData.getAreaId() > 0
                && !this.player.getUnlockedSceneAreas(sceneId).contains(pointData.getAreaId())) {
            this.unlockSceneArea(sceneId, pointData.getAreaId());
        }
        ProgressTriggers.onStateChanged(this.player);
        return true;
    }

    /** A quest locks a waypoint again; the permanent unlock is kept and returns with the point. */
    public boolean lockTransPoint(int sceneId, int pointId) {
        if (sceneId <= 0 || pointId <= 0) return false;
        if (this.player.getForceLockedScenePoints(sceneId).add(pointId)) {
            this.player.sendPacket(PacketScenePointUnlockNotify.lock(sceneId, List.of(pointId)));
        }
        return true;
    }

    /** A quest shows or hides points on the map. */
    public boolean setTransPointVisibility(int sceneId, Collection<Integer> pointIds, boolean visible) {
        if (sceneId <= 0 || pointIds == null || pointIds.isEmpty()) return false;
        var states = this.player.getScenePointVisibility(sceneId);
        var changed = new ArrayList<Integer>();
        for (int pointId : new LinkedHashSet<>(pointIds)) {
            if (pointId <= 0) continue;
            if (!Objects.equals(states.put(pointId, visible), visible)) changed.add(pointId);
        }
        if (!changed.isEmpty()) {
            this.player.sendPacket(PacketScenePointUnlockNotify.visibility(sceneId, changed, visible));
        }
        return true;
    }

    public void unlockSceneArea(int sceneId, int areaId) {
        // Add the area to the list of unlocked areas in its scene.
        this.player.getUnlockedSceneAreas(sceneId).add(areaId);

        // Send packet.
        this.player.sendPacket(new PacketSceneAreaUnlockNotify(sceneId, areaId));
        ProgressTriggers.onStateChanged(this.player);
    }

    /** Give replace costume to player (Amber, Jean, Mona, Rosaria) */
    public void addReplaceCostumes() {
        var currentPlayerCostumes = player.getCostumeList();
        GameData.getAvatarReplaceCostumeDataMap()
                .keySet()
                .forEach(
                        costumeId -> {
                            if (GameData.getAvatarCostumeDataMap().get(costumeId) == null
                                    || currentPlayerCostumes.contains(costumeId)) {
                                return;
                            }
                            this.player.addCostume(costumeId);
                        });
    }

    /** Quest progress */
    public void addQuestProgress(int id, int count) {
        var newCount = player.getPlayerProgress().addToCurrentProgress(String.valueOf(id), count);
        player.save();
        player
                .getQuestManager()
                .queueEvent(QuestContent.QUEST_CONTENT_ADD_QUEST_PROGRESS, id, newCount);
    }

    /** Item history */
    public void addItemObtainedHistory(int id, int count) {
        var newCount = player.getPlayerProgress().addToItemHistory(id, count);
        player.save();
        player.getQuestManager().queueEvent(QuestCond.QUEST_COND_HISTORY_GOT_ANY_ITEM, id, newCount);
    }

    /******************************************************************************************************************
     ******************************************************************************************************************
     * SCENETAGS
     ******************************************************************************************************************
     *****************************************************************************************************************/
    public void addSceneTag(int sceneId, int sceneTagId) {
		player.getSceneTags().computeIfAbsent(sceneId, k -> new HashSet<>()).add(sceneTagId);

		player.sendPacket(new PacketPlayerWorldSceneInfoListNotify(player));
		player.save();
	}

	public void delSceneTag(int sceneId, int sceneTagId) {
		if (player.getSceneTags().get(sceneId) == null) {
			return;
		}

		player.getSceneTags().get(sceneId).remove(sceneTagId);

		if (player.getSceneTags().get(sceneId).isEmpty()) {
			player.getSceneTags().remove(sceneId);
		}

		player.sendPacket(new PacketPlayerWorldSceneInfoListNotify(player));
		player.save();
	}

    public boolean checkSceneTag(int sceneId, int sceneTagId) {
        return player.getSceneTags().get(sceneId).contains(sceneTagId);
    }
}
