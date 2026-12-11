package emu.grasscutter.scripts;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.game.activity.ActivityManager;
import emu.grasscutter.game.dungeons.challenge.DungeonChallenge;
import emu.grasscutter.game.dungeons.challenge.FatherChallenge;
import emu.grasscutter.game.dungeons.challenge.WorldChallenge;
import emu.grasscutter.game.dungeons.challenge.enums.ChallengeType;
import emu.grasscutter.game.dungeons.challenge.enums.FatherChallengeProperty;
import emu.grasscutter.game.dungeons.challenge.factory.ChallengeFactory;
import emu.grasscutter.game.entity.*;
import emu.grasscutter.game.entity.gadget.GadgetWorktop;
import emu.grasscutter.game.entity.gadget.platform.*;
import emu.grasscutter.game.props.*;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.enums.*;
import emu.grasscutter.game.world.*;
import emu.grasscutter.net.proto.BeginCameraSceneLookNotifyOuterClass.BeginCameraSceneLookNotify;
import emu.grasscutter.net.proto.CutSceneExtraParamOuterClass.CutSceneExtraParam;
import emu.grasscutter.net.proto.EnterTypeOuterClass;
import emu.grasscutter.net.proto.VisionTypeOuterClass.VisionType;
import emu.grasscutter.scripts.constants.*;
import emu.grasscutter.scripts.data.*;
import emu.grasscutter.server.packet.send.*;
import io.netty.util.concurrent.FastThreadLocal;
import lombok.val;
import org.luaj.vm2.*;
import org.slf4j.*;

import javax.annotation.Nullable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.*;

import static emu.grasscutter.GameConstants.ENTITY_ID_BIT_SHIFT;
import static emu.grasscutter.game.props.EnterReason.Lua;
import static emu.grasscutter.scripts.ScriptUtils.*;
import static emu.grasscutter.scripts.constants.GroupKillPolicy.*;

@SuppressWarnings("unused")
public class ScriptLib {
    public static final Logger logger = Grasscutter.getLogger();
    private final FastThreadLocal<SceneScriptManager> sceneScriptManager;
    private final FastThreadLocal<SceneGroup> currentGroup;
    private final FastThreadLocal<ScriptArgs> callParams;
    private final FastThreadLocal<GameEntity> currentEntity;
	private final Map<Integer, Map<String, Integer>> groupTempValues = new ConcurrentHashMap<>();

    public ScriptLib() {
        this.sceneScriptManager = new FastThreadLocal<>();
        this.currentGroup = new FastThreadLocal<>();
        this.callParams = new FastThreadLocal<>();
        this.currentEntity = new FastThreadLocal<>();
    }

    public void setSceneScriptManager(SceneScriptManager sceneScriptManager) {
        this.sceneScriptManager.set(sceneScriptManager);
    }

    public void removeSceneScriptManager() {
        this.sceneScriptManager.remove();
    }

    public SceneScriptManager getSceneScriptManager() {
        return Optional.ofNullable(sceneScriptManager.get()).orElse(null);
    }

    private String printTable(LuaTable table) {
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        for (var meta : table.keys()) {
            sb.append(meta).append(":").append(table.get(meta)).append(",");
        }
        sb.append("}");
        return sb.toString();
    }
	
	private int resolveTempValueGroupId(LuaTable table) {
		if (table != null) {
			int groupId = table.get("group_id").optint(0);
			if (groupId > 0) {
				return groupId;
			}

			groupId = table.get("groupId").optint(0);
			if (groupId > 0) {
				return groupId;
			}
		}

		var group = this.currentGroup.getIfExists();
		return group != null ? group.id : 0;
	}

    public void setCurrentGroup(SceneGroup currentGroup) {
        this.currentGroup.set(currentGroup);
    }

    public void setCurrentCallParams(ScriptArgs callArgs) {
        this.callParams.set(callArgs);
    }

    public Optional<SceneGroup> getCurrentGroup() {
        // SB-01: was Optional.of(...), which threw an NPE when no group was set, so the
        // `getCurrentGroup().isEmpty()` guards in this class could never take effect.
        return Optional.ofNullable(this.currentGroup.get());
    }

    public void removeCurrentGroup() {
        this.currentGroup.remove();
    }

    public void setCurrentEntity(GameEntity currentGroup) {
        this.currentEntity.set(currentGroup);
    }

    public void removeCurrentEntity() {
        this.currentEntity.remove();
    }

    public Optional<GameEntity> getCurrentEntity() {
        // SB-01: Optional.ofNullable instead of Optional.of (see getCurrentGroup).
        return Optional.ofNullable(this.currentEntity.get());
    }

    /**
     * SB-01: puts back a previously saved script context (scene script manager, current group,
     * current entity) on this thread. A null value removes that thread-local. Used by callers
     * that set a temporary context and may run nested inside another script call.
     */
    public void restoreContext(SceneScriptManager manager, SceneGroup group, GameEntity entity) {
        if (manager != null) this.sceneScriptManager.set(manager);
        else this.sceneScriptManager.remove();
        if (group != null) this.currentGroup.set(group);
        else this.currentGroup.remove();
        if (entity != null) this.currentEntity.set(entity);
        else this.currentEntity.remove();
    }

    private GameEntity createGadget(int configId, SceneGroup group) {
        var gadget = group.gadgets.get(configId);
        var entity = getSceneScriptManager().createGadget(group.id, group.block_id, gadget);
        if (entity == null) {
            logger.warn("[LUA] Create gadget null with cid: {} gid: {} bid: {}", configId, group.id, group.block_id);
            return null;
        }

        getSceneScriptManager().addEntity(entity);
        return entity;
    }

    @Nullable
    public EntityGadget getCurrentEntityGadget() {
        val entity = currentEntity.getIfExists();
        if (entity instanceof EntityGadget) {
            return (EntityGadget) entity;
        }
        return null;
    }

    private int killGroupEntityWithPolicy(SceneScriptManager sceneScriptManager, SceneGroup group, GroupKillPolicy killPolicy) {

        var targets = new ArrayList<SceneObject>();
        if (killPolicy == GROUP_KILL_MONSTER || killPolicy == GROUP_KILL_ALL) {
            targets.addAll(group.monsters.values());
        }
        if (killPolicy == GROUP_KILL_GADGET || killPolicy == GROUP_KILL_ALL) {
            targets.addAll(group.gadgets.values());
        }

        targets.forEach(o -> {
            var entity = getSceneScriptManager().getScene().getEntityByConfigId(o.config_id, group.id);
            if (entity == null) {
                return;
            }
            getSceneScriptManager().getScene().killEntity(entity, 0);
        });
        return 0;
    }

    private int killGroupEntityWithTable(SceneScriptManager sceneScriptManager, SceneGroup group, LuaTable lists) {

        var monsterList = lists.get("monsters");
        var gadgetList = lists.get("gadgets");
        boolean otherGroup = getCurrentGroup().map(g -> g.id != group.id).orElse(true);

        int[] targets = new int[monsterList.length() + gadgetList.length()];
        int targetsIndex = 0;
        for (int i = 1; i <= monsterList.length(); i++, targetsIndex++) {
            targets[targetsIndex] = monsterList.get(i).optint(-1);
        }
        for (int i = 1; i <= gadgetList.length(); i++, targetsIndex++) {
            targets[targetsIndex] = gadgetList.get(i).optint(-1);
        }

        for (int i = 0; i < targets.length; i++) {
            int cfgId = targets[i];
            if (cfgId <= 0) continue;
            if (otherGroup && i >= monsterList.length()) {
                sceneScriptManager.killGadgetOfGroup(group.id, cfgId);
                continue;
            }
            var entity = sceneScriptManager.getScene().getEntityByConfigId(cfgId, group.id);
            if (entity != null) sceneScriptManager.getScene().killEntity(entity, 0);
        }
        return 0;
    }

    private void printLog(String source, String msg) {
        var currentGroup = this.currentGroup.getIfExists();
        if (currentGroup != null) {
            logger.trace("[LUA] {} {} {}", source, currentGroup.id, msg);
        } else {
            logger.trace("[LUA] {} {}", source, msg);
        }
    }

    public int ActivateDungeonCheckPoint(int var1) {
        logger.debug("[LUA] Call untested ActivateDungeonCheckPoint with {}", var1);

        var dungeonManager = getSceneScriptManager().getScene().getDungeonManager();
        if (dungeonManager == null) {
            return 1;
        }
        return dungeonManager.activateRespawnPoint(var1) ? 0 : 2;
    }

    public synchronized int ActiveChallenge(int challengeId, int challengeIndex, int timeLimitOrGroupId, int groupId, int objectiveKills, int param5) {
        logger.debug("[LUA] Call ActiveChallenge with {},{},{},{},{},{}", challengeId, challengeIndex, timeLimitOrGroupId, groupId, objectiveKills, param5);

        var scene = getSceneScriptManager().getScene();
        var existingChallenge = scene.getRunningChallenge();
        if (existingChallenge != null) {
            logger.warn(
                    "ActiveChallenge: challenge {} of group {} not started, challenge {} of group {} is still running",
                    challengeId,
                    groupId,
                    existingChallenge.getChallengeId(),
                    existingChallenge.getGroup() == null ? 0 : existingChallenge.getGroup().id);
            return 0;
        }

        var players = scene.getPlayers();
        var towerManager = players.isEmpty() ? null : players.get(0).getTowerManager();
        if (towerManager != null && towerManager.isInProgress() && towerManager.getCurrentTimeLimit() > 0) {

            timeLimitOrGroupId = towerManager.getCurrentTimeLimit() - timeLimitOrGroupId;
            if (timeLimitOrGroupId < 0) {
                timeLimitOrGroupId = 0;
            }
        }

        var challenge = ChallengeFactory.getChallenge(
                challengeId,
                challengeIndex,
                timeLimitOrGroupId,
                groupId,
                objectiveKills,
                param5,
                scene,
                getCurrentGroup().get()
        );

        if (challenge == null) {
            return 1;
        }

        if (challenge instanceof DungeonChallenge dungeonChallenge) {

            dungeonChallenge.setStage(getSceneScriptManager().getVariables(groupId).getOrDefault("stage", -1) == 0);
        }

        scene.setChallenge(challenge);
        challenge.start();
        return 0;
    }

    public int AddBlossomScheduleProgressByGroupId(int groupId) {
        logger.debug("[LUA] Call unimplemented AddBlossomScheduleProgressByGroupId with {}", groupId);

        return 0;
    }

    public int AddExtraGroupSuite(int groupId, int suite) {
        logger.debug("[LUA] Call AddExtraGroupSuite with {},{}", groupId, suite);
        SceneGroup group = getSceneScriptManager().getGroupById(groupId);
        SceneGroupInstance groupInstance = getSceneScriptManager().getGroupInstanceById(groupId);
        if (group == null || groupInstance == null || group.monsters == null) {
            return 1;
        }
        var suiteData = group.getSuiteByIndex(suite);
        if (suiteData == null) {
            Grasscutter.getLogger().warn("trying to get suite that doesn't exist: {} {}", groupId, suite);
            return 1;
        }
        this.getSceneScriptManager().addGroupSuite(groupInstance, suiteData);
        this.getSceneScriptManager().rememberScriptGadgets(groupInstance, suiteData);
        return 0;
    }

    public int AddPlayerGroupVisionType(int[] uids, int[] var2) {
        logger.debug("[LUA] Call unimplemented AddPlayerGroupVisionType with {} {}", uids, var2);

        return 0;
    }

    public int AddQuestProgress(String var1) {
        logger.debug("[LUA] Call AddQuestProgress with {}", var1);
        for (var player : getSceneScriptManager().getScene().getPlayers()) {
            player.getPlayerProgress().addToCurrentProgress(var1, 1);
            player.getQuestManager().queueEvent(QuestCond.QUEST_COND_LUA_NOTIFY, var1);
            player.getQuestManager().queueEvent(QuestContent.QUEST_CONTENT_LUA_NOTIFY, var1);
        }

        return 0;
    }

    public int FinishGlidingExam(int questId, boolean success) {
        var player = getSceneScriptManager().getScene().getWorld().getHost();
        var quest = player.getQuestManager().getQuestById(questId);
        if (quest != null && quest.getState() == QuestState.QUEST_STATE_UNFINISHED) {
            var result = success ? QuestContent.QUEST_CONTENT_FINISH_PLOT
                    : QuestContent.QUEST_CONTENT_NOT_FINISH_PLOT;
            player.getQuestManager().queueEvent(result, questId, 0);
        }
        return 0;
    }


    public int AddSceneTag(int sceneId, int sceneTagId) {
        logger.debug("[LUA] Call AddSceneTag with {}, {}", sceneId, sceneTagId);
        getSceneScriptManager().getScene().getHost().getProgressManager().addSceneTag(sceneId, sceneTagId);
        return 0;
    }

    public int AddTeamEntityGlobalFloatValue(int[] sceneUidList, String key, int value) {
        return setTeamGlobalValue(sceneUidList, key, value, true);
    }

    public int AssignPlayerShowTemplateReminder(int var1, LuaTable var2) {
        logger.debug("[LUA] Call unimplemented AssignPlayerShowTemplateReminder {} {}", var1, var2);

        return 0;
    }

    public int AttachChildChallenge(
            int fatherIndex, int childIndex, int childChallengeId, int[] params, LuaTable uidList, LuaTable goalTable) {
        var manager = sceneScriptManager.getIfExists();
        var group = currentGroup.getIfExists();
        if (manager == null || group == null) {
            return 1;
        }
        var scene = manager.getScene();
        var fatherChallenge =
                scene.getFatherChallenges().get(Scene.fatherChallengeKey(group.id, fatherIndex));
        if (fatherChallenge == null) {
            return 2;
        }
        // An unknown challenge-data id would NPE inside the factory; skip it.
        if (GameData.getDungeonChallengeConfigDataMap().get(childChallengeId) == null) {
            return 3;
        }
        int p3 = params != null && params.length > 0 ? params[0] : 0;
        int p4 = params != null && params.length > 1 ? params[1] : 0;
        int p5 = params != null && params.length > 2 ? params[2] : 0;
        int p6 = params != null && params.length > 3 ? params[3] : 0;
        var child = ChallengeFactory.getChallenge(childIndex, childChallengeId, p3, p4, p5, p6, scene, group);
        // First slice: only factory-supported child types (kill-count etc.) that resolved a real
        // group are usable; a null/mismatched group means the param layout is not this type -> skip.
        if (child == null || child.getGroup() == null) {
            logger.debug(
                    "[LUA] AttachChildChallenge: child {} not buildable (params {}), skipped",
                    childChallengeId,
                    Arrays.toString(params));
            return 4;
        }
        fatherChallenge.attachChild(childIndex, child);
        return 0;
    }

    public int AutoMonsterTide(int sourceId, int groupId, Integer[] ordersConfigId, int tideCount, int sceneLimit, int param6) {
        logger.debug("[LUA] Call AutoMonsterTide with {},{},{},{},{},{}", sourceId, groupId, ordersConfigId, tideCount, sceneLimit, param6);

        SceneGroup group = getSceneScriptManager().getGroupById(groupId);
        if (group == null || group.monsters == null) {
            return 1;
        }
        this.getSceneScriptManager().startMonsterTideInGroup(Integer.toString(sourceId), group, ordersConfigId, tideCount, sceneLimit);
        return 0;
    }

    public int BeginCameraSceneLook(LuaTable parameters) {
        if (parameters == null || !parameters.get("look_pos").istable()) {
            return 1;
        }

        var lookPosition = luaTableToPositionOrNull(parameters.get("look_pos").checktable());
        var followPosition = parameters.get("follow_pos");
        var notify = BeginCameraSceneLookNotify.newBuilder()
                .setLookPos(lookPosition.toProto())
                .setDuration((float) parameters.get("duration").optdouble(0))
                .setIsForce(parameters.get("is_force").optboolean(false))
                .setIsAllowInput(parameters.get("is_allow_input").optboolean(true))
                .setIsForceWalk(parameters.get("is_force_walk").optboolean(false))
                .setIsRecoverKeepCurrent(parameters.get("is_recover_keep_current").optboolean(true))
                .setIsSetFollowPos(parameters.get("is_set_follow_pos").optboolean(false))
                .setIsAbsFollowPos(parameters.get("is_abs_follow_pos").optboolean(false))
                .setIsSetScreenXy(parameters.get("is_set_screen_XY").optboolean(false))
                .setScreenX((float) parameters.get("screen_x").optdouble(0))
                .setScreenY((float) parameters.get("screen_y").optdouble(0))
                .setIsChangePlayMode(parameters.get("is_change_play_mode").optboolean(false))
                .setKeepRotTypeValue(parameters.get("keep_rot_type").optint(0))
                .setCustomRadius((float) parameters.get("custom_radius").optdouble(0))
                .setDisableProtect(parameters.get("disable_protect").optint(0))
                .setBlendType(parameters.get("blend_type").optint(0))
                .setBlendDuration((float) parameters.get("blend_duration").optdouble(0));
        if (followPosition.istable()) {
            notify.setFollowPos(luaTableToPositionOrNull(followPosition.checktable()).toProto());
        }

        var scene = getSceneScriptManager().getScene();
        var event = callParams.getIfExists();
        var source = event == null ? null : scene.getEntityById(event.source_eid);
        var target = source instanceof EntityAvatar avatar ? avatar.getPlayer() : scene.getHost();
        var packet = new PacketBeginCameraSceneLookNotify(notify.build());
        Runnable sendCamera = parameters.get("is_broadcast").optboolean(false)
                ? () -> scene.broadcastPacket(packet)
                : () -> {
                    if (target != null && target.getScene() == scene) {
                        target.sendPacket(packet);
                    }
                };
        long delayMs = Math.round(parameters.get("delay").optdouble(0) * 1000);
        if (delayMs > 0) {
            CompletableFuture.delayedExecutor(delayMs, TimeUnit.MILLISECONDS).execute(sendCamera);
        } else {
            sendCamera.run();
        }
        return 0;
    }

    public int CancelGroupTimerEvent(int groupID, String source) {
        logger.debug("[LUA] Call CancelGroupTimerEvent");
        return sceneScriptManager.get().cancelGroupTimerEvent(groupID, source);
    }

    public int CauseDungeonFail() {
        logger.debug("[LUA] Call CauseDungeonFail");
        var scriptManager = sceneScriptManager.getIfExists();
        if (scriptManager == null) {
            return 1;
        }

        var dungeonManager = scriptManager.getScene().getDungeonManager();
        if (dungeonManager == null) {
            return 2;
        }

        dungeonManager.failDungeon();
        return 0;
    }

    public int ChangeGroupGadget(LuaTable table) {
        logger.debug("[LUA] Call ChangeGroupGadget with {}, current group {}", printTable(table), getCurrentGroup().get().id);
        var configId = table.get("config_id").toint();
        var state = table.get("state").toint();

        var entity = getSceneScriptManager().getScene().getEntityByConfigId(configId, getCurrentGroup().get().id);
        if (entity == null) {
            return 1;
        }

        if (entity instanceof EntityGadget entityGadget) {
            entityGadget.updateState(state);
            return 0;
        }

        return 1;
    }

    public LuaValue ChangeGroupVariableValue(String var, int value) {
        logger.debug("[LUA] Call ChangeGroupVariableValue with {},{}", var, value);
        val groupId = currentGroup.get().id;
        val variables = getSceneScriptManager().getVariables(groupId);

        val old = variables.getOrDefault(var, 0);
        variables.put(var, old + value);
        getSceneScriptManager().callEvent(new ScriptArgs(groupId, EventType.EVENT_VARIABLE_CHANGE, old + value, old).setEventSource(var));
        return LuaValue.ZERO;
    }

    public int ChangeGroupVariableValueByGroup(String var, int value, int groupId) {
        logger.debug("[LUA] Call ChangeGroupVariableValueByGroup with {},{}", var, groupId);
        val variables = getSceneScriptManager().getVariables(groupId);

        val old = variables.getOrDefault(var, 0);
        variables.put(var, old + value);
        getSceneScriptManager().callEvent(new ScriptArgs(groupId, EventType.EVENT_VARIABLE_CHANGE, old + value, old).setEventSource(var));
        return 0;
    }

    public int ChangeToTargetLevelTag(int var1) {
        logger.debug("[LUA] Call unimplemented ChangeToTargetLevelTag with {}", var1);
        return 0;
    }

    public boolean CheckIsInMpMode() {
        logger.debug("[LUA] Call CheckIsInMpMode");
        return this.getSceneScriptManager().getScene().getWorld().isMultiplayer();
    }

    public int CheckRemainGadgetCountByGroupId(LuaTable table) {
        logger.debug("[LUA] Call CheckRemainGadgetCountByGroupId with {}", printTable(table));
        var groupId = table.get("group_id").toint();

        var count = getSceneScriptManager().getScene().getEntities().values().stream()
                .filter(g -> g instanceof EntityGadget entityGadget && entityGadget.getGroupId() == groupId)
                .count();
        return (int) count;
    }

    public boolean CheckSceneTag(int sceneId, int sceneTagId) {
        logger.debug("[LUA] Call CheckSceneTag with {}, {}", sceneId, sceneTagId);
        return getSceneScriptManager().getScene().getHost().getProgressManager().checkSceneTag(sceneId, sceneTagId);
    }

    public int ClearPlayerEyePoint(int var1) {
        logger.debug("[LUA] Call unimplemented ClearPlayerEyePoint with {}", var1);

        return 0;
    }

    public int CreateBlossomChestByGroupId(int groupId, int var2) {
        logger.debug("[LUA] Call unimplemented CreateBlossomChestByGroupId with {} {}", groupId, var2);

        return 0;
    }

    public int CreateChannellerSlabCampRewardGadget(int configId) {
        logger.debug("[LUA] Call unimplemented CreateChannellerSlabCampRewardGadget {}", configId);

        var group = currentGroup.getIfExists();
        if (group == null) {
            return 1;
        }
        createGadget(configId, group);

        return 0;
    }

    public int CreateEffigyChallengeMonster(int var1, int[] var2) {
        logger.debug("[LUA] Call unimplemented CreateEffigyChallengeMonster with {} {}", var1, var2);

        return 0;
    }

    public int CreateFatherChallenge(int fatherIndex, int challengeId, int timeLimit, LuaTable goalTable) {
        var manager = sceneScriptManager.getIfExists();
        var group = currentGroup.getIfExists();
        if (manager == null || group == null) {
            return 1;
        }
        int success = goalTable == null ? 0 : goalTable.get("success").optint(0);
        var scene = manager.getScene();
        long key = Scene.fatherChallengeKey(group.id, fatherIndex);
        var stale = scene.getFatherChallenges().remove(key);
        if (stale != null) {
            stale.finish(false);
        }
        // Father = a timer WorldChallenge with no triggers; its goal is the number of completed
        // child challenges. paramList carries (success, timeLimit) for the begin packet.
        var father =
                new WorldChallenge(
                        scene, group, challengeId, fatherIndex, List.of(success, timeLimit), timeLimit, success, List.of());
        scene.getFatherChallenges().put(key, new FatherChallenge(father, success, group.id));
        return 0;
    }

    public int CreateGadget(LuaTable table) {
        logger.debug("[LUA] Call CreateGadget with {}", printTable(table));
        var configId = table.get("config_id").toint();

        if (configId == 0) {
            Grasscutter.getLogger().warn("Tried to CreateGadget with config_id 0: {}", printTable(table));
            return 0;
        }

        var group = getCurrentGroup();

        if (group.isEmpty()) {
            return 1;
        }
        createGadget(configId, group.get());

        return 0;
    }

    public int CreateGroupTimerEvent(int groupID, String source, double time) {
        logger.debug("[LUA] Call CreateGroupTimerEvent with {} {} {}", groupID, source, time);
        return sceneScriptManager.get().createGroupTimerEvent(groupID, source, time);
    }

    public int CreateMonster(LuaTable table) {
        logger.debug("[LUA] Call CreateMonster with {}", printTable(table));
        var configId = table.get("config_id").toint();
        var delayTime = table.get("delay_time").toint();

        if (getCurrentGroup().isEmpty()) {
            return 1;
        }

        getSceneScriptManager().spawnMonstersByConfigId(getCurrentGroup().get(), configId, delayTime);
        return 0;
    }

    public int CreateMonsterFaceAvatar(LuaTable var1) {
        logger.debug("[LUA] Call unimplemented CreateMonsterFaceAvatar with {}", printTable(var1));

        return 0;
    }

    public int DelPlayerGroupVisionType(int[] uids, int[] var2) {
        logger.debug("[LUA] Call unimplemented DelPlayerGroupVisionType with {} {}", uids, var2);

        return 0;
    }

    public int DelSceneTag(int sceneId, int sceneTagId) {
        logger.debug("[LUA] Call DelSceneTag with {}, {}", sceneId, sceneTagId);
        getSceneScriptManager().getScene().getHost().getProgressManager().delSceneTag(sceneId, sceneTagId);
        return 0;
    }

    public int DelWorktopOption(int var1) {
        logger.debug("[LUA] Call DelWorktopOption with {}", var1);
        var callParams = this.callParams.getIfExists();
        var group = this.currentGroup.getIfExists();
        if (callParams == null || group == null) {
            return 1;
        }
        var configId = callParams.param1;
        var entity = getSceneScriptManager().getScene().getEntityByConfigId(configId, getCurrentGroup().get().id);
        if (!(entity instanceof EntityGadget gadget)) {
            return 1;
        }

        if (!(gadget.getContent() instanceof GadgetWorktop worktop)) {
            return 2;
        }

        worktop.removeWorktopOption(callParams.param2);

        var scene = getSceneScriptManager().getScene();
        Grasscutter.getGameServer().getScheduler().scheduleDelayedTask(() -> {
            scene.broadcastPacket(new PacketWorktopOptionNotify(gadget));
        }, 1);

        return 0;
    }

    public int DelWorktopOptionByGroupId(int groupId, int configId, int option) {
        logger.debug("[LUA] Call DelWorktopOptionByGroupId with {},{},{}", groupId, configId, option);
        val entity = getSceneScriptManager().getScene().getEntityByConfigId(configId, groupId);

        if (!(entity instanceof EntityGadget gadget)) {
            return 1;
        }

        if (!(gadget.getContent() instanceof GadgetWorktop worktop)) {
            return 1;
        }

        worktop.removeWorktopOption(option);
        getSceneScriptManager().getScene().broadcastPacket(new PacketWorktopOptionNotify(gadget));

        return 0;
    }

    public int EndTimeAxis(String identifier) {
        logger.debug("[LUA] Call EndTimeAxis");
        this.getCurrentGroup()
                .ifPresent(group -> this.getSceneScriptManager().stopTimeAxis(group.id, identifier));
        return 0;
    }

    public int EndAllTimeAxis() {
        logger.debug("[LUA] Call EndAllTimeAxis");
        this.getCurrentGroup().ifPresent(group -> this.getSceneScriptManager().stopTimeAxes(group.id));
        return 0;
    }

    public int PauseTimeAxis(String identifier) {
        logger.debug("[LUA] Call PauseTimeAxis with {}", identifier);
        var axis = this.getSceneScriptManager().getTimeAxis(this.currentGroup.get().id, identifier);
        if (axis == null) return 1;
        axis.pause();
        return 0;
    }

    public int ContinueTimeAxis(String identifier) {
        logger.debug("[LUA] Call ContinueTimeAxis with {}", identifier);
        var axis = this.getSceneScriptManager().getTimeAxis(this.currentGroup.get().id, identifier);
        if (axis == null) return 1;
        axis.start();
        return 0;
    }

    /** The loaded flow group with this ID (0 is the calling group), or null if it isn't one. */
    private SceneGroupInstance getFlowGroup(int groupId) {
        int id = groupId == 0 && this.currentGroup.getIfExists() != null ? this.currentGroup.get().id : groupId;
        var group = getSceneScriptManager().getGroupById(id);
        return group == null || !group.isFlow() ? null : getSceneScriptManager().getGroupInstanceById(id);
    }

    public int GoToFlowSuite(int groupId, int suite) {
        logger.debug("[LUA] Call GoToFlowSuite with {},{}", groupId, suite);
        var instance = this.getFlowGroup(groupId);
        int previous = instance == null ? 0 : instance.getActiveSuiteId();
        if (instance == null || !getSceneScriptManager().goToFlowSuite(instance, suite)) return 1;
        instance.save();
        getSceneScriptManager().shareSolvedPuzzle(instance, previous);
        return 0;
    }

    public int SetFlowSuite(int groupId, int suite) {
        logger.debug("[LUA] Call SetFlowSuite with {},{}", groupId, suite);
        var instance = this.getFlowGroup(groupId);
        int previous = instance == null ? 0 : instance.getActiveSuiteId();
        if (instance == null || !getSceneScriptManager().setFlowSuite(instance, suite)) return 1;
        getSceneScriptManager().shareSolvedPuzzle(instance, previous);
        return 0;
    }

    public int AddExtraFlowSuite(int groupId, int suite, int policy) {
        logger.debug("[LUA] Call AddExtraFlowSuite with {},{},{}", groupId, suite, policy);
        var instance = this.getFlowGroup(groupId);
        boolean complete = policy == FlowSuiteOperatePolicy.COMPLETE.ordinal();
        if (instance == null || !getSceneScriptManager().addExtraFlowSuite(instance, suite, complete)) {
            return 1;
        }
        instance.save();
        return 0;
    }

    public int RemoveExtraFlowSuite(int groupId, int suite, int policy) {
        logger.debug("[LUA] Call RemoveExtraFlowSuite with {},{},{}", groupId, suite, policy);
        var instance = this.getFlowGroup(groupId);
        if (instance == null || !getSceneScriptManager().removeExtraFlowSuite(instance, suite)) return 1;
        instance.save();
        return 0;
    }

    /** The group stays as it is until it unloads, and never loads again. */
    public int SetGroupDead(int groupId) {
        logger.debug("[LUA] Call SetGroupDead with {}", groupId);
        int id = groupId == 0 ? this.currentGroup.get().id : groupId;
        var instance = getSceneScriptManager().getGroupInstanceById(id);
        if (instance == null) return 1;
        instance.setEnded(true);
        instance.save();
        return 0;
    }

    public int ExecuteGroupLua(int groupId, String function, LuaTable params) {
        logger.debug("[LUA] Call ExecuteGroupLua with {},{},{}", groupId, function, printTable(params));
        var group = getSceneScriptManager().getGroupById(groupId);
        if (group == null) return 1;
        return getSceneScriptManager().executeGroupFunction(group, function, params);
    }

    public int GetGroupLogicStateValue(String name) {
        return getSceneScriptManager().getVariables(this.currentGroup.get().id).getOrDefault(name, 0);
    }

    public int GetGadgetConfigId(LuaTable table) {
        logger.debug("[LUA] Call GetGadgetConfigId with {}", printTable(table));
        var entity = getSceneScriptManager().getScene().getEntityById(table.get("gadget_eid").toint());
        return entity instanceof EntityBaseGadget ? entity.getConfigId() : 0;
    }

    public int GetMonsterConfigId(LuaTable table) {
        logger.debug("[LUA] Call GetMonsterConfigId with {}", printTable(table));
        var entity = getSceneScriptManager().getScene().getEntityById(table.get("monster_eid").toint());
        return entity instanceof EntityMonster ? entity.getConfigId() : 0;
    }

    /** The config IDs of the living monsters of a group. */
    public LuaTable GetGroupAliveMonsterList(int groupId) {
        logger.debug("[LUA] Call GetGroupAliveMonsterList with {}", groupId);
        var result = new LuaTable();
        for (var entity : getSceneScriptManager().getScene().getEntities().values()) {
            if (entity instanceof EntityMonster && entity.getGroupId() == groupId && entity.isAlive()) {
                result.set(result.length() + 1, LuaValue.valueOf(entity.getConfigId()));
            }
        }
        return result;
    }

    public boolean CheckIsInGroup(int groupId, int configId) {
        logger.debug("[LUA] Call CheckIsInGroup with {},{}", groupId, configId);
        int id = groupId == 0 ? this.currentGroup.get().id : groupId;
        return getSceneScriptManager().getScene().getEntityByConfigId(configId, id) != null;
    }

    public boolean IsInRegion(int uid, int regionConfigId) {
        logger.debug("[LUA] Call IsInRegion with {},{}", uid, regionConfigId);
        var group = this.currentGroup.get();
        var region = group.regions == null ? null : group.regions.get(regionConfigId);
        return region != null
                && getSceneScriptManager().getScene().getPlayers().stream()
                        .anyMatch(p -> p.getUid() == uid && region.contains(p.getPosition()));
    }

    private Player getPlayerOfWorld(int uid) {
        var world = getSceneScriptManager().getScene().getWorld();
        return world.getPlayers().stream()
                .filter(p -> p.getUid() == uid)
                .findFirst()
                .orElse(world.getHost());
    }

    public int GetChainLevel(int uid, int chainId) {
        logger.debug("[LUA] Call GetChainLevel with {},{}", uid, chainId);
        var player = this.getPlayerOfWorld(uid);
        return player == null ? 0 : player.getGadgetChainLevels().getOrDefault(chainId, 0);
    }

    public int SetChainLevel(int chainId, int level, boolean notify) {
        logger.debug("[LUA] Call SetChainLevel with {},{},{}", chainId, level, notify);
        var scripts = getSceneScriptManager();
        var host = scripts.getScene().getWorld().getHost();
        if (host == null) return 1;
        var old = host.getGadgetChainLevels().put(chainId, level);
        if (old != null && old == level) return 0;
        host.save();
        for (var partner : host.getQuestManager().getCoopPartners()) {
            partner.getGadgetChainLevels().merge(chainId, level, Math::max);
            partner.save();
        }
        scripts.getTriggersByEvent(EventType.EVENT_GADGET_CHAIN_LEVEL_CHANGE).stream()
                .map(t -> t.getCurrentGroup().id)
                .distinct()
                .forEach(
                        id ->
                                scripts.callEvent(
                                        new ScriptArgs(
                                                id, EventType.EVENT_GADGET_CHAIN_LEVEL_CHANGE, level, chainId)));
        return 0;
    }

    public int ShowReminderByUid(LuaTable uids, int reminderId) {
        logger.debug("[LUA] Call ShowReminderByUid with {},{}", printTable(uids), reminderId);
        for (var player : getSceneScriptManager().getScene().getPlayers()) {
            for (int i = 1; i <= uids.length(); i++) {
                if (uids.get(i).toint() == player.getUid()) {
                    player.sendPacket(new PacketDungeonShowReminderNotify(reminderId));
                }
            }
        }
        return 0;
    }

    public boolean IsChallengeStartedByChallengeId(int challengeId) {
        var challenge = getSceneScriptManager().getScene().getChallenge();
        return challenge != null && challenge.inProgress() && challenge.getChallengeId() == challengeId;
    }

    public boolean IsChallengeStartedByChallengeIndex(int groupId, int challengeIndex) {
        var challenge = getSceneScriptManager().getScene().getChallenge();
        return challenge != null
                && challenge.inProgress()
                && challenge.getGroup().id == groupId
                && challenge.getChallengeIndex() == challengeIndex;
    }

    /** The game itself knows where it is deadly. The server has nothing to change here. */
    public int ChangeDeathZone(int configId, LuaTable state) {
        logger.debug("[LUA] Call ChangeDeathZone with {},{}", configId, printTable(state));
        return 0;
    }

    // These only record statistics or write to the log.

    public int MarkGroupLuaAction(LuaValue name, LuaValue transaction, LuaValue params) {
        return 0;
    }

    public int PrintGroupWarning(LuaValue message) {
        logger.debug("[LUA] PrintGroupWarning {}", message);
        return 0;
    }

    public int TryRecordActivityPushTips(LuaValue id) {
        return 0;
    }

    public int EnterWeatherArea(int var1) {
        logger.debug("[LUA] Call unimplemented EnterWeatherArea with {}", var1);

        return 0;
    }

    public int ExpeditionChallengeEnterRegion(boolean var1) {
        logger.debug("[LUA] unimplemented Call ExpeditionChallengeEnterRegion with {}", var1);

        return 0;
    }

    public int FinishExpeditionChallenge() {
        logger.debug("[LUA] unimplemented Call FinishExpeditionChallenge");

        return 0;
    }

    public int ForceRefreshAuthorityByConfigId(int var1, int uid) {
        logger.debug("[LUA] Call unimplemented ForceRefreshAuthorityByConfigId with {} {}", var1, uid);

        return 0;
    }

    public int GadgetPlayUidOp(int groupId, int gadget_crucible, int var3, int var4, String var5, int var6) {
        logger.debug("[LUA] Call unimplemented GadgetPlayUidOp with {}, {}, {}, {}, {}, {}", groupId, gadget_crucible, var3, var4, var5, var6);

        return 0;
    }

    public LuaTable GetActivityOpenAndCloseTimeByScheduleId(int scheduleId) {
        logger.debug("[LUA] Call GetActivityOpenAndCloseTimeByScheduleId with {}", scheduleId);
        var result = new LuaTable();
        var activityConfig = ActivityManager.getScheduleActivityConfigMap().get(scheduleId);

        if (activityConfig != null) {
            result.set(1, LuaValue.valueOf(activityConfig.getBeginTime().getTime()));
            result.set(2, LuaValue.valueOf(activityConfig.getEndTime().getTime()));
        }

        return result;
    }

    public int GetAvatarEntityIdByUid(int uid) {
        logger.debug("[LUA] Call unchecked GetAvatarEntityIdByUid with {}", uid);

        var entity = getSceneScriptManager().getScene().getEntities().values().stream()
                .filter(e -> e instanceof EntityAvatar && ((EntityAvatar) e).getPlayer().getUid() == uid)
                .findFirst();
        return entity.map(GameEntity::getId).orElse(0);
    }

    public int GetChannellerSlabLoopDungeonLimitTime() {
        logger.debug("[LUA] Call unimplemented GetChannellerSlabLoopDungeonLimitTime");

        return 0;
    }

    public int GetContextGroupId() {
        logger.debug("[LUA] Call GetContextGroupId");
        EntityGadget gadget = getCurrentEntityGadget();
        if (gadget == null) return -1;

        return gadget.getGroupId();
    }

    public int GetCurTriggerCount() {
        logger.debug("[LUA] Call GetCurTriggerCount");

        return getSceneScriptManager().getTriggerCount();
    }

    public int GetEffigyChallengeMonsterLevel() {
        logger.debug("[LUA] Call unimplemented GetEffigyChallengeMonsterLevel");

        return 0;
    }

    public int GetEntityIdByConfigId(int configId) {
        logger.debug("[LUA] Call GetEntityIdByConfigId with {}", configId);

        var entity = getSceneScriptManager().getScene().getEntityByConfigId(configId, getCurrentGroup().get().id);
        return entity != null ? entity.getId() : 0;
    }

    public int GetGadgetIdByEntityId(int entityId) {
        logger.debug("[LUA] Call GetGadgetIdByEntityId with {}", entityId);
        var entity = getSceneScriptManager().getScene().getEntityById(entityId);
        if (!(entity instanceof EntityBaseGadget)) {
            return 0;
        }
        return ((EntityBaseGadget) entity).getGadgetId();
    }

    public int GetGadgetStateByConfigId(int groupId, int configId) {
		logger.debug("[LUA] Call GetGadgetStateByConfigId with {},{}", groupId, configId);

		var scene = getSceneScriptManager().getScene();

		int resolvedGroupId = groupId;
		if (resolvedGroupId == 0) {
			var group = this.currentGroup.getIfExists();
			resolvedGroupId = group != null ? group.id : 0;
		}

		if (resolvedGroupId <= 0) {
			return 0;
		}

		var entity = scene.getEntityByConfigId(configId, resolvedGroupId);

		if (entity instanceof EntityGadget gadget) {
			return gadget.getState();
		}

		if (resolvedGroupId == FrostbearingTree.ICE_GROUP
				&& (configId == FrostbearingTree.ICE || configId == FrostbearingTree.ORB)) {
			// The orb's group-load script needs to distinguish an absent gadget from one in its default state.
			return -1;
		}

		// Fallback for scripts that query gadget state during group load before the gadget has actually been spawned as a runtime EntityGadget.

		SceneGroup group = getSceneScriptManager().getGroupById(resolvedGroupId);
		if (group != null && group.gadgets != null) {
			var metaGadget = group.gadgets.get(configId);
			if (metaGadget != null) {
				return metaGadget.state;
			}
		}

		return 0;
	}

    public int GetGameHour() {
        logger.debug("[LUA] Call GetGameHour");
        return getSceneScriptManager().getScene().getWorld().getGameTimeHours();
    }

    public int GetGroupMonsterCount() {
        int returnValue = (int) getSceneScriptManager().getScene().getEntities().values().stream()
                .filter(e -> e instanceof EntityMonster && e.getGroupId() == currentGroup.get().id)
                .count();
        logger.debug("[LUA] Call GetGroupMonsterCount = {}", returnValue);
        return returnValue;
    }

    public int GetGroupMonsterCountByGroupId(int groupId) {
        int returnValue = (int) getSceneScriptManager().getScene().getEntities().values().stream()
                .filter(e -> e instanceof EntityMonster && e.getGroupId() == groupId)
                .count();
        logger.debug("[LUA] Call GetGroupMonsterCountByGroupId with {} = {}", groupId, returnValue);
        return returnValue;
    }

    public int GetGroupSuite(int groupId) {
        logger.debug("[LUA] Call GetGroupSuite with {}", groupId);
        var instance = getSceneScriptManager().getGroupInstanceById(groupId);
        if (instance != null) return instance.getActiveSuiteId();
        return 0;
    }

    public int GetGroupTempValue(String name, LuaTable table) {
		int groupId = resolveTempValueGroupId(table);

		int value =
				this.groupTempValues
						.getOrDefault(groupId, Collections.emptyMap())
						.getOrDefault(name, 0);

		logger.debug("[LUA] Call GetGroupTempValue with groupId={}, {} = {}", groupId, name, value);
		return value;
	}
	
	public int SetGroupTempValue(String name, int value, LuaTable table) {
		int groupId = resolveTempValueGroupId(table);

		if ("weatherId".equals(name) && shouldBlockScriptWeather(value)) {
			logger.debug("[LUA] Blocked SetGroupTempValue weatherId={} and stored 0 instead.", value);
			value = 0;
			forceDefaultWeatherForScenePlayers();
		}

		if (groupId <= 0) {
			logger.warn(
					"[LUA] SetGroupTempValue failed: could not resolve group id for {} = {}, params={}",
					name,
					value,
					table != null ? printTable(table) : "{}");
			return 1;
		}

		this.groupTempValues
				.computeIfAbsent(groupId, ignored -> new ConcurrentHashMap<>())
				.put(name, value);

		logger.debug("[LUA] Call SetGroupTempValue with groupId={}, {} = {}", groupId, name, value);
		return 0;
	}

    public int ChangeGroupTempValue(String name, int delta, LuaTable table) {
        int groupId = resolveTempValueGroupId(table);
        if (groupId <= 0) {
            return 1;
        }
        if (delta != 0) {
            int value = groupTempValues.computeIfAbsent(groupId, ignored -> new ConcurrentHashMap<>())
                    .merge(name, delta, Integer::sum);
            getSceneScriptManager().callEvent(
                    new ScriptArgs(groupId, EventType.EVENT_VARIABLE_CHANGE, value, value - delta)
                            .setEventSource(name));
        }
        return 0;
    }

    public int GetGroupVariableValue(String var) {
        int returnValue = getSceneScriptManager().getVariables(currentGroup.get().id).getOrDefault(var, 0);
        logger.debug("[LUA] Call GetGroupVariableValue with {} = {}", var, returnValue);
        return returnValue;
    }

    public int GetGroupVariableValueByGroup(String var, int groupId) {
		var variables = getSceneScriptManager().getVariables(groupId);
		int returnValue = variables != null ? variables.getOrDefault(var, 0) : 0;
		logger.debug("[LUA] Call GetGroupVariableValueByGroup with {},{} = {}", var, groupId, returnValue);
		return returnValue;
	}

    /**
     * The world owner's quest state. With Seamless Co-Op on, a step that only a guest is on counts as
     * active too, unless the owner's quests use the group that asks.
     */
    private int getWorldQuestState(int questId) {
        var scene = getSceneScriptManager().getScene();
        var quest = scene.getWorld().getHost().getQuestManager().getQuestById(questId);
        var state = quest == null ? QuestState.QUEST_STATE_NONE : quest.getState();
        if (state != QuestState.QUEST_STATE_UNFINISHED
                && scene.getWorld().getHost().getQuestManager().isCoopQuesting()) {
            int groupId = this.getCurrentGroup().map(group -> group.id).orElse(0);
            for (var player : scene.getPlayers()) {
                if (player == scene.getWorld().getHost()) continue;
                var guestQuest = player.getQuestManager().getQuestById(questId);
                if (guestQuest != null
                        && guestQuest.getState() == QuestState.QUEST_STATE_UNFINISHED
                        && scene.getGuestQuestGroups().isFree(player, groupId)) {
                    return QuestState.QUEST_STATE_UNFINISHED.getValue();
                }
            }
        }
        return state.getValue();
    }

    public int GetHostQuestState(int questId) {
        logger.debug("[LUA] Call GetHostQuestState with {}", questId);
        return this.getWorldQuestState(questId);
    }

    public int GetHuntingMonsterExtraSuiteIndexVec() {
        logger.debug("[LUA] Call unimplemented GetHuntingMonsterExtraSuiteIndexVec");

        return 0;
    }

    public int GetLanternRiteValue() {
        logger.debug("[LUA] Call unimplemented GetLanternRiteValue");

        return 0;
    }

    public int GetMonsterIdByEntityId(int entityId) {
        logger.debug("[LUA] Call GetMonsterIdByEntityId with {}", entityId);
        var entity = getSceneScriptManager().getScene().getEntityById(entityId);
        if (!(entity instanceof EntityMonster)) {
            return 0;
        }
        return ((EntityMonster) entity).getMonsterData().getId();
    }

    public int[] GetOpeningDungeonListByRosterId(int var1) {
        logger.debug("[LUA] Call unimplemented GetOpeningDungeonListByRosterId with {}", var1);
        return new int[] {0, 0};
    }

    public LuaTable GetPosByEntityId(int entityId) {
        logger.debug("[LUA] Call unchecked GetPosByEntityId with {}", entityId);

        var entity = getSceneScriptManager().getScene().getEntityById(entityId);
        return posToLua(entity != null ? entity.getPosition() : null);
    }

    public int GetQuestState(int entityId, int questId) {
        logger.debug("[LUA] Call GetQuestState with {} {}", entityId, questId);

        return this.getWorldQuestState(questId);
    }

    public int GetRegionConfigId(LuaTable var1) {
        logger.debug("[LUA] Call GetRegionConfigId with {}", printTable(var1));
        var EntityId = var1.get("region_eid").toint();
        var entity = getSceneScriptManager().getScene().getScriptManager().getRegionById(EntityId);
        if (entity == null) {
            return -1;
        }
        return entity.getConfigId();
    }

    public int GetRegionEntityCount(LuaTable table) {
        logger.debug("[LUA] Call GetRegionEntityCount with {}", printTable(table));
        var regionId = table.get("region_eid").toint();
        var entityType = table.get("entity_type").toint();
        var region = this.getSceneScriptManager().getRegionById(regionId);
        if (region == null) {
            return 0;
        }
        return (int) region.getEntities().stream().filter(e -> e >> ENTITY_ID_BIT_SHIFT == entityType).count();
    }

    public LuaTable GetRotationByEntityId(int entityId) {
        logger.debug("[LUA] Call unchecked GetRotationByEntityId with {}", entityId);

        var entity = getSceneScriptManager().getScene().getEntityById(entityId);
        return posToLua(entity != null ? entity.getRotation() : null);
    }

    public LuaTable GetSceneUidList() {
        logger.debug("[LUA] Call unchecked GetSceneUidList");

        var scriptManager = sceneScriptManager.getIfExists();
        if (scriptManager == null) {
            return new LuaTable();
        }
        var players = scriptManager.getScene().getPlayers();
        var result = new LuaTable();
        for (int i = 0; i < players.size(); i++) {
            result.set(i + 1, LuaValue.valueOf(players.get(i).getUid()));
        }
        return result;
    }

    public long GetServerTime() {
        logger.debug("[LUA] Call unchecked GetServerTime");

        return new Date().getTime();
    }

    public int GoToGroupSuite(int groupId, int suite) {
        logger.debug("[LUA] Call GoToGroupSuite with {},{}", groupId, suite);
        SceneGroup group = getSceneScriptManager().getGroupById(groupId);
        SceneGroupInstance groupInstance = getSceneScriptManager().getGroupInstanceById(groupId);
        if (group == null || groupInstance == null || group.monsters == null) {
            return 1;
        }
        var suiteData = group.getSuiteByIndex(suite);
        if (suiteData == null) {
            return 1;
        }

        if (groupInstance.getActiveSuiteId() == 0 || groupInstance.getActiveSuiteId() != suite) {
            groupInstance.getDeadEntities().clear();
            this.getSceneScriptManager().forgetGadgetKills(groupId);
            groupInstance.getScriptGadgets().clear();
            this.getSceneScriptManager().addGroupSuite(groupInstance, suiteData);
            int previous = groupInstance.getActiveSuiteId();
            groupInstance.setActiveSuiteId(suite);
            this.saveFinishedSuite(groupInstance, previous);
        }

        return 0;
    }

    /** A finished puzzle must also stay finished if the server stops before the group is unloaded. */
    private void saveFinishedSuite(SceneGroupInstance groupInstance, int previousSuite) {
        if (getSceneScriptManager().getFinishedSuite(groupInstance) == 0) return;
        groupInstance.save();
        getSceneScriptManager().shareSolvedPuzzle(groupInstance, previousSuite);
    }

    public int InitTimeAxis(String identifier, LuaTable delays, boolean shouldLoop) {
        if (this.getCurrentGroup().isEmpty()) {
            logger.debug("[LUA] Call InitTimeAxis without a group");
            return 0;
        }

        var scriptManager = this.getSceneScriptManager();
        var group = this.getCurrentGroup().get();

        var points = new long[delays.length()];
        for (int i = 0; i < points.length; i++) {
            points[i] = Math.round(delays.get(i + 1).todouble() * 1000);
        }
        Arrays.sort(points);
        if (points.length == 0 || points[0] < 0 || (shouldLoop && points[points.length - 1] == 0)) {
            return 1;
        }

        var timeAxis = new SceneTimeAxis(
                scriptManager, group.id, identifier, points, shouldLoop);
        scriptManager.initTimeAxis(timeAxis);
        timeAxis.start();

        return 0;
    }

    public boolean IsPlayerAllAvatarDie(int sceneUid) {
        logger.debug("[LUA] Call unchecked IsPlayerAllAvatarDie with {}", sceneUid);
        var playerEntities = getSceneScriptManager().getScene().getEntities().values().stream().filter(e -> e.getEntityType() == EntityType.Avatar).toList();
        for (GameEntity p : playerEntities) {
            var player = (EntityAvatar) p;
            if (player.isAlive()) {
                return false;
            }
        }
        return true;
    }

    public int KillEntityByConfigId(LuaTable table) {
        logger.debug("[LUA] Call KillEntityByConfigId with {}", printTable(table));
        var configId = table.get("config_id");
        if (configId == LuaValue.NIL) {
            return 1;
        }
        var entity = getSceneScriptManager().getScene().getEntityByConfigId(configId.toint(), getCurrentGroup().get().id);
        if (entity == null) {
            return 0;
        }
        getSceneScriptManager().getScene().killEntity(entity, 0);
        return 0;
    }

    public int KillExtraGroupSuite(int groupId, int suite) {
        logger.debug("[LUA] Call KillExtraGroupSuite with {},{}", groupId, suite);
        SceneGroup group = getSceneScriptManager().getGroupById(groupId);
        if (group == null || group.monsters == null) {
            return 1;
        }
        var suiteData = group.getSuiteByIndex(suite);
        if (suiteData == null) {
            return 1;
        }
        this.getSceneScriptManager().killGroupSuite(group, suiteData);
        this.getSceneScriptManager().forgetScriptGadgets(groupId, suiteData.gadgets);
        return 0;
    }

    public int KillGroupEntity(LuaTable var1) {
        logger.debug("[LUA] Call KillGroupEntity with {}", printTable(var1));

        var sceneManager = sceneScriptManager.getIfExists();
        var groupId = var1.get("group_id").optint(-1);
        var killPolicyId = var1.get("kill_policy").optint(-1);
        var gadgetList = var1.get("gadgets");
        if (groupId == -1 || sceneManager == null) {
            return 1;
        }
        var group = sceneManager.getGroupById(groupId);
        if (group == null) {
            return 2;
        }
        if (killPolicyId != -1) {
            var killPolicy = GroupKillPolicy.values()[killPolicyId];
            return killGroupEntityWithPolicy(sceneManager, group, killPolicy);
        }
        return killGroupEntityWithTable(sceneManager, group, var1);
    }

    /** Records a player action (puzzle solved, challenge stage...) for the achievements tracking it. */
    public int MarkPlayerAction(int var1, int var2, int var3) {
        var scene = getSceneScriptManager() == null ? null : getSceneScriptManager().getScene();
        if (scene == null) return 0;
        for (var player : scene.getPlayers()) {
            emu.grasscutter.game.achievement.AchievementTriggers.onPlayerAction(player, var1, var2, var3, scene.getId());
        }
        return 0;
    }

    public int ModifyClimatePolygonParamTable(int var1, LuaTable var2) {
        logger.debug("[LUA] Call unimplemented ModifyClimatePolygonParamTable with {} {}", var1, printTable(var2));

        return 0;
    }

    public int ModifyFatherChallengeProperty(int challengeId, int propertyTypeIndex, int value) {
        val propertyType = FatherChallengeProperty.values()[propertyTypeIndex];
        logger.debug("[LUA] Call unimplemented ModifyFatherChallengeProperty with {} {} {}", challengeId, propertyType.name(), value);

        return 0;
    }

    public int MoveAvatarByPointArray(int uid, int targetId, LuaTable var3, String var4) {
        logger.debug("[LUA] Call unimplemented MoveAvatarByPointArray with {} {} {} {}", uid, targetId, printTable(var3), var4);

        return 0;
    }

    public int MoveAvatarByPointArrayWithTemplate(int uid, int pointarray_id, int[] routelist, int var4, LuaTable var5) {
        logger.debug("[LUA] Call unimplemented MoveAvatarByPointArrayWithTemplate with {} {} {} {} {}", uid, pointarray_id, routelist, var4, printTable(var5));

        return 0;
    }

    public int MovePlayerToPos(LuaTable var1) {
        logger.debug("[LUA] Call unchecked MovePlayerToPos with {}", printTable(var1));

        return TransPlayerToPos(var1);
    }

    public int PlayCutScene(int cutsceneId, int timeoutSeconds) {
        logger.debug("[LUA] PlayCutScene {} with timeout {}", cutsceneId, timeoutSeconds);
        var manager = getSceneScriptManager();
        getCurrentGroup().ifPresent(group -> manager.awaitDungeonCutscene(group.id, cutsceneId, timeoutSeconds));
        manager.getScene().broadcastPacket(new PacketCutsceneBeginNotify(cutsceneId));

        return 0;
    }

    public int PlayCutSceneWithParam(int cutsceneId, int waitForOthers, LuaTable parameterGroups) {
        if (parameterGroups == null) {
            return 1;
        }

        var parameters = new ArrayList<CutSceneExtraParam>(parameterGroups.length());
        for (int i = 1; i <= parameterGroups.length(); i++) {
            var group = parameterGroups.get(i);
            if (!group.istable()) {
                return 1;
            }
            var parameter = CutSceneExtraParam.newBuilder();
            for (int j = 1; j <= group.length(); j++) {
                var value = group.get(j);
                if (!value.isnumber()) {
                    return 1;
                }
                parameter.addDetailParamList(value.todouble());
            }
            parameters.add(parameter.build());
        }

        getSceneScriptManager().getScene()
                .broadcastPacket(new PacketCutsceneBeginNotify(cutsceneId, waitForOthers != 0, parameters));
        return 0;
    }

    public void PrintContextLog(Object msg) {
		printLog("PrintContextLog", String.valueOf(msg));
	}

	public void PrintLog(Object msg) {
		printLog("PrintLog", String.valueOf(msg));
	}

    public int RefreshBlossomDropRewardByGroupId(int groupId) {
        logger.debug("[LUA] Call unimplemented RefreshBlossomDropRewardByGroupId with {}", groupId);

        return 0;
    }

    public int RefreshBlossomGroup(LuaTable var1) {
        logger.debug("[LUA] Call unimplemented RefreshBlossomGroup with {}", printTable(var1));

        return 0;
    }

    public int RefreshGroup(LuaTable table) {
        logger.debug("[LUA] Call improperly implemented RefreshGroup with {}", printTable(table));

        int groupId = table.get("group_id").toint();
        int suite = table.get("suite").toint();
        SceneGroupInstance groupInstance = getSceneScriptManager().getGroupInstanceById(groupId);
        if (groupInstance == null) {
            logger.warn("[LUA] trying to refresh unloaded group {}", groupId);
            return 1;
        }
        // A trigger on EVENT_GADGET_CREATE that refreshes its own group (e.g. 133103567) would
        // re-fire on the gadgets the refresh just spawned and loop forever. Skip that echo.
        var event = callParams.getIfExists();
        long now = System.nanoTime();
        if (event != null && event.type == EventType.EVENT_GADGET_CREATE
                && groupInstance.getLastScriptRefreshNanos() != 0
                && now - groupInstance.getLastScriptRefreshNanos() < 3_000_000_000L) {
            logger.debug("[LUA] RefreshGroup {} skipped: re-entered from its own GADGET_CREATE", groupId);
            return 0;
        }
        groupInstance.setLastScriptRefreshNanos(now);
        getSceneScriptManager().forgetGadgetKills(groupId);
        groupInstance.getScriptGadgets().clear();
        int previous = groupInstance.getActiveSuiteId();
        getSceneScriptManager().refreshGroup(groupInstance, suite, false);
        this.saveFinishedSuite(groupInstance, previous);
        return 0;
    }

    public int RefreshHuntingClueGroup() {
        var scene = getSceneScriptManager().getScene();
        var host = scene.getWorld().getHost();
        if (host != null) {
            getCurrentGroup().ifPresent(group -> host.getHuntingManager().refresh(scene, group));
        }

        return 0;
    }

    public int RemoveEntityByConfigId(int groupId, int entityType, int configId) {
        logger.debug("[LUA] Call RemoveEntityByConfigId");
        val entity = getSceneScriptManager().getScene().getEntityByConfigId(configId, groupId);
        if (entity == null || entity.getEntityType().getValue() != entityType) {
            return 1;
        }
        getSceneScriptManager().getScene().removeEntity(entity, VisionType.VisionType_VISION_REMOVE);
        getSceneScriptManager().forgetScriptGadgets(groupId, List.of(configId));
        return 0;
    }

    public int RemoveExtraGroupSuite(int groupId, int suite) {
        logger.debug("[LUA] Call RemoveExtraGroupSuite with {},{}", groupId, suite);
        SceneGroup group = getSceneScriptManager().getGroupById(groupId);
        if (group == null || group.monsters == null) {
            return 1;
        }
        var suiteData = group.getSuiteByIndex(suite);
        if (suiteData == null) {
            return 1;
        }
        this.getSceneScriptManager().removeGroupSuite(group, suiteData);
        this.getSceneScriptManager().forgetScriptGadgets(groupId, suiteData.gadgets);
        return 0;
    }

    public int RevokePlayerShowTemplateReminder(int var1, LuaValue var2) {
        logger.debug("[LUA] Call unimplemented RevokePlayerShowTemplateReminder {} {}", var1, var2);

        return 0;
    }

    public int ScenePlaySound(LuaTable soundInfo) {
        logger.debug("[LUA] Call ScenePlaySound with {}", printTable(soundInfo));
        val luaSoundName = soundInfo.get("sound_name");
        val luaIsBroadcast = soundInfo.get("is_broadcast");
        val luaPlayPosition = soundInfo.get("play_pos");
        val luaPlayType = soundInfo.get("play_type");
        val soundName = luaSoundName.optjstring(null);
        val isBroadcast = luaIsBroadcast.optboolean(true);
        val playPosition = luaToPos(luaPlayPosition);
        val playType = luaPlayType.optint(0);
        sceneScriptManager.get().getScene().broadcastPacket(new PacketScenePlayerSoundNotify(playPosition, soundName, playType));
        return 0;
    }

    public int sendCloseCommonTipsToClient() {
        logger.debug("[LUA] Call unchecked sendCloseCommonTipsToClient");
        sceneScriptManager.get().getScene().broadcastPacket(new PacketCloseCommonTipsNotify());
        return 0;
    }

    public int SendServerMessageByLuaKey(String var1, int[] var2) {
        logger.debug("[LUA] Call unimplemented SendServerMessageByLuaKey with {} {}", var1, var2);

        return 0;
    }

    public int sendShowCommonTipsToClient(String title, String content, int closeTime) {
        logger.debug("[LUA] Call sendShowCommonTipsToClient with {}, {}, {}", title, content, closeTime);
        sceneScriptManager.get().getScene().broadcastPacket(new PacketShowCommonTipsNotify(title, content, closeTime));
        return 0;
    }

    public int SetBlossomScheduleStateByGroupId(int groupId, int scene) {
        logger.debug("[LUA] Call unimplemented SetBlossomScheduleStateByGroupId with {} {}", groupId, scene);

        return 0;
    }

    public int SetEntityServerGlobalValueByConfigId(int cfgId, String sgvName, int value) {
        logger.debug("[LUA] Call SetEntityServerGlobalValueByConfigId with {}, {}, {}", cfgId, sgvName, value);
        var scriptManager = this.getSceneScriptManager();
        if (scriptManager == null) return 1;
        var scene = scriptManager.getScene();
        var entity = scene.getEntityByConfigId(cfgId, getCurrentGroup().get().id);
        if (entity == null) return 2;
        scene.runWhenHostInitialized(() -> scene.broadcastPacket(
                new PacketServerGlobalValueChangeNotify(entity, sgvName, value)));
        return 0;
    }

    public int SetEntityServerGlobalValueByEntityId(int entityId, String sgvName, int value) {
        logger.debug("[LUA] Call SetEntityServerGlobalValueByEntityId with {}, {}, {}", entityId, sgvName, value);
        var scriptManager = this.getSceneScriptManager();
        if (scriptManager == null) return 1;
        var scene = scriptManager.getScene();
        scene.runWhenHostInitialized(() -> scene.broadcastPacket(
                new PacketServerGlobalValueChangeNotify(entityId, sgvName, value)));
        return 0;
    }

    public int SetEnvironmentEffectState(int var1, String var2, int[] var3, int[] var4) {
        logger.debug("[LUA] Call unimplemented SetEnvironmentEffectState with {} {} {} {}", var1, var2, var3, var4);
        return 0;
    }

    public int SetGadgetEnableInteract(int groupId, int configId, boolean enable) {
        logger.debug("[LUA] Call SetGadgetEnableInteract with {} {} {}", groupId, configId, enable);
        var scriptManager = getSceneScriptManager();
        if (scriptManager == null) return -1;
        var entity = scriptManager.getScene().getEntityByConfigId(configId, groupId);
        if (!(entity instanceof EntityGadget gadget)) {
            return -1;
        }
        gadget.setInteractEnabled(enable);
        return 0;
    }

    public int SetGadgetStateByConfigId(int configId, int gadgetState) {
        logger.debug("[LUA] Call SetGadgetStateByConfigId with {},{}, current group {}", configId, gadgetState, getCurrentGroup().get().id);
        GameEntity entity = getSceneScriptManager().getScene().getEntityByConfigId(configId, getCurrentGroup().get().id);
        if (!(entity instanceof EntityGadget gadget)) {
            return 1;
        }
        gadget.updateState(gadgetState);
        return 0;
    }

    public int SetGroupGadgetStateByConfigId(int groupId, int configId, int state) {
		logger.debug(
				"[LUA] Call SetGroupGadgetStateByConfigId with groupId={}, configId={}, state={}",
				groupId,
				configId,
				state);
		int resolvedGroupId = groupId;
		if (resolvedGroupId == 0) {
			var group = this.currentGroup.getIfExists();
			resolvedGroupId = group != null ? group.id : 0;
		}

		if (resolvedGroupId <= 0) {
			return 1;
		}
		var entity = getSceneScriptManager().getScene().getEntityByConfigId(configId, resolvedGroupId);

		if (entity instanceof EntityGadget gadget) {
			gadget.updateState(state);
			return 0;
		}
		return 0;
	}

    public int SetGroupReplaceable(int groupId, boolean value) {
        logger.debug("[LUA] Call unchecked SetGroupReplaceable with {} {}", groupId, value);
        var group = getSceneScriptManager().getGroupById(groupId);
        if (group != null && group.is_replaceable != null) {
            group.is_replaceable.value = value;
            return 0;
        }
        return 1;
    }

    public int SetGroupLogicStateValue(String name, int value) {
        return SetGroupVariableValue(name, value);
    }

    public int SetGroupVariableValue(String var, int value) {
        logger.debug("[LUA] Call SetGroupVariableValue with {},{}", var, value);
        val groupId = currentGroup.get().id;
        val variables = getSceneScriptManager().getVariables(groupId);
        val old = variables.getOrDefault(var, value);
        variables.put(var, value);
        getSceneScriptManager().callEvent(new ScriptArgs(groupId, EventType.EVENT_VARIABLE_CHANGE, value, old).setEventSource(var));
        return 0;
    }

    public int SetGroupVariableValueByGroup(String var, int value, int groupId) {
        logger.debug("[LUA] Call SetGroupVariableValueByGroup with {},{},{}", var, value, groupId);
        val variables = getSceneScriptManager().getVariables(groupId);
        val old = variables.getOrDefault(var, value);
        variables.put(var, value);
        getSceneScriptManager().callEvent(new ScriptArgs(groupId, EventType.EVENT_VARIABLE_CHANGE, value, old).setEventSource(var));
        return 0;
    }

    public int SetHandballGalleryBallPosAndRot(int galleryId, LuaTable position, LuaTable rotation) {
        logger.debug("[LUA] Call unimplemented SetHandballGalleryBallPosAndRot with {} {} {}", galleryId, printTable(position), printTable(rotation));

        return 0;
    }

    public int SetIsAllowUseSkill(int canUse) {
        logger.debug("[LUA] Call SetIsAllowUseSkill with {}", canUse);
        getSceneScriptManager().getScene().broadcastPacket(new PacketCanUseSkillNotify(canUse == 1));
        return 0;
    }

    public int SetMonsterBattleByGroup(int configId, int groupId) {
        logger.debug("[LUA] Call SetMonsterBattleByGroup with {} {}", configId, groupId);

        var entity = getSceneScriptManager().getScene().getEntityByConfigId(configId, groupId);
        if (entity instanceof EntityMonster monster) {
            this.getSceneScriptManager().getScene().broadcastPacket(new PacketMonsterForceAlertNotify(monster.getId()));
        }
        return 0;
    }

    public int SetPlatformPointArray(int entityConfigId, int pointArrayId, int[] var3, LuaTable var4) {
        logger.debug("[LUA] Call unchecked SetPlatformPointArray with {} {} {} {}", entityConfigId, pointArrayId, var3, printTable(var4));

        val entity = getSceneScriptManager().getScene().getEntityByConfigId(entityConfigId, getCurrentGroup().get().id);
        if (entity == null) {
            return 1;
        }
        if (!(entity instanceof EntityGadget entityGadget)) {
            return 2;
        }

        var routeConfig = entityGadget.getRouteConfig();
        if (!(routeConfig instanceof PointArrayRoute)) {
            routeConfig = new PointArrayRoute((entityGadget).getMetaGadget());
            entityGadget.setRouteConfig(routeConfig);
        }

        val configRoute = (PointArrayRoute) routeConfig;

        if (configRoute.getPointArrayId() == pointArrayId) {
            return -1;
        }

        configRoute.setPointArrayId(pointArrayId);

        sceneScriptManager.get().getScene().broadcastPacket(new PacketPlatformChangeRouteNotify(entityGadget));

        return -1;
    }

    public int SetPlatformRouteId(int entityConfigId, int routeId) {
        logger.debug("[LUA] Call SetPlatformRouteId {} {}", entityConfigId, routeId);

        val entity = getSceneScriptManager().getScene().getEntityByConfigId(entityConfigId, getCurrentGroup().get().id);
        if (entity == null) {
            return 1;
        }
        if (!(entity instanceof EntityGadget entityGadget)) {
            return 2;
        }

        var routeConfig = entityGadget.getRouteConfig();
        if (!(routeConfig instanceof ConfigRoute)) {
            var metaGadget = entityGadget.getMetaGadget();
            routeConfig = metaGadget == null
                    ? new ConfigRoute(entityGadget.getRotation().clone(), false, false, 0)
                    : new ConfigRoute(metaGadget);
            entityGadget.setRouteConfig(routeConfig);
        }

        val configRoute = (ConfigRoute) routeConfig;
        if (configRoute.getRouteId() == routeId) {
            return 0;
        }

        configRoute.setRouteId(routeId);
        configRoute.setStartIndex(0);
        configRoute.setStarted(false);
        for (var task : configRoute.getScheduledIndexes()) {
            sceneScriptManager.get().getScene().getScheduler().cancelTask(task);
        }
        configRoute.getScheduledIndexes().clear();

        sceneScriptManager.get().getScene().broadcastPacket(new PacketPlatformChangeRouteNotify(entityGadget));
        return 0;
    }

    public int SetPlayerInteractOption(String var1) {
        logger.debug("[LUA] Call unimplemented SetPlayerInteractOption {}", var1);

        return 0;
    }

    public int SetTeamEntityGlobalFloatValue(int[] sceneUidList, String key, int value) {
        return setTeamGlobalValue(sceneUidList, key, value, false);
    }

    public int SetTeamServerGlobalValue(int sceneUid, String key, int value) {
        return setTeamGlobalValue(new int[] {sceneUid}, key, value, false);
    }

    // Shared helper for the team/server global-value script calls (SGV_* ability flags, _CD_Type,
    // etc.): store a named value on each listed player team (avatar) entity and notify clients so
    // ability/gadget logic that reads the global value stays in sync. add=true accumulates.
    private int setTeamGlobalValue(int[] uids, String key, int value, boolean add) {
        var scriptManager = sceneScriptManager.getIfExists();
        if (scriptManager == null || key == null || uids == null) {
            return 1;
        }
        var scene = scriptManager.getScene();
        for (int uid : uids) {
            var player = scene.getPlayers().stream().filter(p -> p.getUid() == uid).findFirst().orElse(null);
            if (player == null) {
                continue;
            }
            var entity = player.getTeamManager().getCurrentAvatarEntity();
            if (entity == null) {
                continue;
            }
            float current = add ? entity.getGlobalAbilityValues().getOrDefault(key, 0f) : 0f;
            float newValue = current + value;
            entity.getGlobalAbilityValues().put(key, newValue);
            scene.broadcastPacket(new PacketServerGlobalValueChangeNotify(entity, key, newValue));
        }
        return 0;
    }

    public int SetWeatherAreaState(int weatherId, int climateType) {
		if (shouldBlockScriptWeather(weatherId)) {
			logger.debug(
					"[LUA] Blocked scripted weather {} and forced default weather instead.",
					weatherId);

			forceDefaultWeatherForScenePlayers();
			return 0;
		}

		logger.debug("[LUA] Call SetWeatherAreaState with {} {}", weatherId, climateType);
		this.getSceneScriptManager().getScene().getPlayers()
				.forEach(p -> p.setPersistentWeather(weatherId, ClimateType.getTypeByValue(climateType)));
		return 0;
	}

    public int SetWorktopOptions(LuaTable table) {
        logger.debug("[LUA] Call SetWorktopOptions with {}", printTable(table));
        var callParams = this.callParams.getIfExists();
        var group = this.currentGroup.getIfExists();
        if (callParams == null || group == null) {
            return 1;
        }
        var configId = callParams.param1;
        var entity = getSceneScriptManager().getScene().getEntityByConfigId(configId, getCurrentGroup().get().id);

        var worktopOptions = new int[table.length()];
        for (int i = 1; i <= table.length(); i++) {
            worktopOptions[i - 1] = table.get(i).optint(-1);
        }
        if (!(entity instanceof EntityGadget gadget) || worktopOptions.length == 0) {
            return 2;
        }

        if (!(gadget.getContent() instanceof GadgetWorktop worktop)) {
            return 3;
        }

        worktop.addWorktopOptions(worktopOptions);
        var scene = this.getSceneScriptManager().getScene();

        synchronized (this.getSceneScriptManager().getScene()) {
            scene.broadcastPacket(new PacketWorktopOptionNotify(gadget));
        }
        return 0;
    }

    public int SetWorktopOptionsByGroupId(int groupId, int configId, int[] options) {
        logger.debug("[LUA] Call SetWorktopOptionsByGroupId with {},{},{}", groupId, configId, options);
        val entity = getSceneScriptManager().getScene().getEntityByConfigId(configId, groupId);

        if (!(entity instanceof EntityGadget gadget)) {
            return 1;
        }

        if (!(gadget.getContent() instanceof GadgetWorktop worktop)) {
            return 2;
        }

        worktop.addWorktopOptions(options);
        this.getSceneScriptManager().getScene().broadcastPacket(new PacketWorktopOptionNotify(gadget));

        return 0;
    }

    public int ShowClientGuide(String guideName) {
        logger.debug("[LUA] Call unchecked ShowClientGuide with {}", guideName);
        if (GameData.getGuideTriggerDataStringMap().get(guideName) != null) {

            return 1;
        }
        sceneScriptManager.get().getScene().broadcastPacket(new PacketShowClientGuideNotify(guideName));
        return 0;
    }

    public int ShowReminder(int reminderId) {
        logger.debug("[LUA] Call ShowReminder with {}", reminderId);
        getSceneScriptManager().getScene().broadcastPacket(new PacketDungeonShowReminderNotify(reminderId));
        return 0;
    }

    public int ShowReminderRadius(int reminderId, LuaTable center, int radius) {
        if (center == null || radius < 0) {
            return 1;
        }

        var position = luaTableToPositionOrNull(center);
        var packet = new PacketDungeonShowReminderNotify(reminderId);
        for (var player : getSceneScriptManager().getScene().getPlayers()) {
            if (player.getPosition().computeDistance(position) <= radius) {
                player.sendPacket(packet);
            }
        }
        return 0;
    }

    public synchronized int StartChallenge(int challengeIndex, int challengeId, int[] params) {
        var manager = sceneScriptManager.getIfExists();
        var group = currentGroup.getIfExists();
        var data = GameData.getDungeonChallengeConfigDataMap().get(challengeId);
        if (manager == null || group == null || data == null || params == null || params.length != 6
                || data.getChallengeType() != ChallengeType.CHALLENGE_TRIGGER2_AVOID_TRIGGER1) {
            return 1;
        }

        var scene = manager.getScene();
        var active = scene.getChallenge();
        if (active != null && active.inProgress()) {
            return 1;
        }

        // Balloon routes settle through their gadget death and platform point scripts.
        var challenge = new WorldChallenge(scene, group, challengeId, challengeIndex,
                Arrays.stream(params).boxed().toList(), 0, 0, List.of());
        scene.setChallenge(challenge);
        challenge.start();
        return 0;
    }

    public int StartFatherChallenge(int fatherIndex) {
        var manager = sceneScriptManager.getIfExists();
        var group = currentGroup.getIfExists();
        if (manager == null || group == null) {
            return 1;
        }
        var fatherChallenge =
                manager.getScene().getFatherChallenges().get(Scene.fatherChallengeKey(group.id, fatherIndex));
        if (fatherChallenge == null) {
            return 2;
        }
        fatherChallenge.start();
        return 0;
    }

    public int StartGallery(int galleryId) {
        return sceneScriptManager.get().getScene().getGalleryManager().start(galleryId) ? 0 : 1;
    }

    public int SetPlayerStartGallery(int galleryId, LuaTable uids) {
        var scene = getSceneScriptManager().getScene();
        for (int index = 1; index <= uids.length(); index++) {
            int uid = uids.get(index).toint();
            if (scene.getPlayers().stream().anyMatch(player -> player.getUid() == uid)) {
                return StartGallery(galleryId);
            }
        }
        return 1;
    }

    public int StartHomeGallery(int galleryId, int uid) {
        logger.debug("[LUA] Call unimplemented StartHomeGallery with {} {}", galleryId, uid);

        return 0;
    }

    public int StartPlatform(int configId) {
        logger.debug("[LUA] Call StartPlatform {} ", configId);
        val entity = sceneScriptManager.get().getScene().getEntityByConfigId(configId, getCurrentGroup().get().id);
        if (!(entity instanceof EntityGadget entityGadget)) {
            return 1;
        }

        return entityGadget.startPlatform() ? 0 : 2;
    }

    public int StartSealBattle(int gadgetId, LuaTable rules) {
        if (rules.get("battle_type").toint() != SealBattleType.KILL_MONSTER.ordinal()) {
            return 0;
        }

        var group = getCurrentGroup().orElse(null);
        if (group == null) {
            return 1;
        }

        return getSceneScriptManager().startKillSealBattle(
                group.id, gadgetId, rules.get("monster_group_id").toint(),
                rules.get("max_progress").toint(), rules.get("kill_time").toint());
    }

    public int StopChallenge(int challengeIndex, int result) {
        var manager = sceneScriptManager.getIfExists();
        var group = currentGroup.getIfExists();
        if (manager == null || group == null) {
            return 1;
        }
        var fatherChallenge =
                manager
                        .getScene()
                        .getFatherChallenges()
                        .remove(Scene.fatherChallengeKey(group.id, challengeIndex));
        if (fatherChallenge != null) {
            fatherChallenge.finish(result == 1);
            return 0;
        }
        var challenge = manager.getScene().getChallenge();
        if (challenge != null && challenge.getGroup().id == group.id
                && challenge.getChallengeIndex() == challengeIndex) {
            if (result == 1) {
                challenge.done();
            } else {
                challenge.fail();
            }
        }
        return 0;
    }

    public int StopGallery(int galleryId, boolean failed) {
        return sceneScriptManager.get().getScene().getGalleryManager().stop(galleryId, failed) ? 0 : 1;
    }

    public int StopPlatform(int configId) {
        logger.debug("[LUA] Call StopPlatform {} ", configId);
        val entity = sceneScriptManager.get().getScene().getEntityByConfigId(configId, getCurrentGroup().get().id);
        if (!(entity instanceof EntityGadget entityGadget)) {
            return 1;
        }

        return entityGadget.stopPlatform() ? 0 : 2;
    }

    public int TowerCountTimeStatus(int isDone, int var2) {
        logger.debug("[LUA] Call unimplemented TowerCountTimeStatus with {},{}", isDone, var2);

        return 0;
    }

    public int TowerMirrorTeamSetUp(int team, int var1) {
        logger.debug("[LUA] Call TowerMirrorTeamSetUp with {},{}", team, var1);
        getSceneScriptManager().unloadCurrentMonsterTide();
        // This is the mid-chamber team swap on two-team floors, driven from the floor's Lua.
        var players = getSceneScriptManager().getScene().getPlayers();
        if (players.isEmpty()) {
            return 0;
        }
        players.get(0).getTowerManager().mirrorTeamSetUp(team - 1);
        return 0;
    }

    public int TransPlayerToPos(LuaTable var1) {
        logger.debug("[LUA] Call unchecked TransPlayerToPos with {}", printTable(var1));

        var targetsTable = var1.get("uid_list");
        var pos = var1.get("pos");
        var rot = var1.get("rot");
        var radius = var1.get("radius");
        if (targetsTable.isnil() || !targetsTable.istable() || targetsTable.length() == 0 || pos.isnil()) {
            return 1;
        }
        ArrayList<Integer> targets = new ArrayList<>(targetsTable.length());
        for (int i = 1; i <= targetsTable.length(); i++) {
            targets.add(targetsTable.get(i).optint(-1));
        }

        var x = pos.get("x");
        var y = pos.get("y");
        var z = pos.get("z");

        var scriptManager = sceneScriptManager.getIfExists();
        if (scriptManager == null || !x.isnumber() || !y.isnumber() || !z.isnumber()) {
            return 2;
        }

        var targetPos = new Position(x.tofloat(), y.tofloat(), z.tofloat());

        var scene = scriptManager.getScene();
        for (var player : List.copyOf(scene.getPlayers())) {
            if (!targets.contains(player.getUid())) {
                continue;
            }
            player.getPosition().set(targetPos);
            if (rot.istable()) {
                player.getRotation().set(rot.get("x").tofloat(), rot.get("y").tofloat(), rot.get("z").tofloat());
            }
            player.sendPacket(new PacketPlayerEnterSceneNotify(player,
                    EnterTypeOuterClass.EnterType.EnterType_ENTER_GOTO, Lua, scene.getId(), targetPos));
            player.sendPacket(new PacketEnterScenePeerNotify(player));
        }
        return 0;
    }

    public int TryReallocateEntityAuthority(int uid, int endConfig, int var3) {
        logger.debug("[LUA] Call unimplemented TryReallocateEntityAuthority with {} {} {}", uid, endConfig, var3);

        return 0;
    }

    public int UnfreezeGroupLimit(int dungeonEntryId) {

        logger.debug("[LUA] Call UnfreezeGroupLimit with {}", dungeonEntryId);

        // SB-11: was getPlayers().get(0) only, and threw on a missing manager or empty scene.
        var scriptManager = sceneScriptManager.getIfExists();
        if (scriptManager == null || scriptManager.getScene() == null) return 1;
        var scene = scriptManager.getScene();
        var point = GameData.getScenePointEntryById(scene.getId(), dungeonEntryId);
        if (point != null && "DungeonEntry".equals(point.getPointData().getType())
                && point.getPointData().isGroupLimit()) {
            // Some scripts resend the unlock on approach or group load.
            if (scene.getId() == 3) {
                boolean puzzleSolved = switch (dungeonEntryId) {
                    case 50 -> isDungeonMonumentActivated(133004088, 342);
                    case 107 -> isDungeonMonumentActivated(133102758, 758006);
                    default -> true;
                };
                if (!puzzleSolved) return 0;
            }
            return updateDungeonEntry(dungeonEntryId);
        }
        for (var player : scene.getPlayers()) {
            player.sendPacket(new PacketUnfreezeGroupLimitNotify(dungeonEntryId, scene.getId()));
        }

        return 0;
    }

    private boolean isDungeonMonumentActivated(int groupId, int configId) {
        var monument = getSceneScriptManager().getScene().getEntityByConfigId(configId, groupId);
        return monument instanceof EntityGadget gadget && gadget.getState() == ScriptGadgetState.GearStart;
    }

    public int ForceUnlockDungeonEntry(int dungeonEntryId) {
        return updateDungeonEntry(dungeonEntryId);
    }

    public int RefreshDungeonEntryPrompt(int dungeonEntryId) {
        return updateDungeonEntry(dungeonEntryId);
    }

    private int updateDungeonEntry(int dungeonEntryId) {
        var scriptManager = sceneScriptManager.getIfExists();
        if (scriptManager == null || scriptManager.getScene() == null) {
            return 1;
        }

        var scene = scriptManager.getScene();
        int sceneId = scene.getId();

        for (var player : scene.getPlayers()) {
            boolean newlyAdded =
                    player.getUnlockedScenePoints(sceneId).add(dungeonEntryId);

            player.sendPacket(new PacketGetScenePointRsp(player, sceneId));

            if (newlyAdded) {
                player.sendPacket(
                        new PacketScenePointUnlockNotify(sceneId, dungeonEntryId));
                player.save();
            }

            player.sendPacket(
                    new PacketUnfreezeGroupLimitNotify(dungeonEntryId, sceneId));
        }

        return 0;
    }

    public int UnlockFloatSignal(int groupId, int gadgetSignalId) {
        logger.debug("[LUA] Call unimplemented UnlockFloatSignal with {} {}", groupId, gadgetSignalId);

        return 0;
    }

    public int GetOfferingLevel(int offeringId) {
        var host = getSceneScriptManager().getScene().getHost();
        int level = host == null ? 0 : host.getOfferingLevel(offeringId);
        logger.debug("[LUA] Call GetOfferingLevel {} = {}", offeringId, level);
        return level;
    }

    public int UnlockScenePoint(int pointId) {
        logger.debug("[LUA] Call UnlockScenePoint {}", pointId);
        var scene = getSceneScriptManager().getScene();
        for (var player : scene.getPlayers()) {
            player.getProgressManager().unlockTransPoint(scene.getId(), pointId, false);
        }
        return 0;
    }

    public int UnlockForce(int force) {
        logger.debug("[LUA] Call UnlockForce {}", force);
        getSceneScriptManager().getScene().unlockForce(force);
        return 0;
    }

    public int UpdatePlayerGalleryScore(int galleryId, LuaTable score) {
        return getSceneScriptManager().getScene().getGalleryManager().updateScore(galleryId, score) ? 0 : -1;
    }

    public int CreateVariable(String type, Object value) {
        logger.debug("[LUA] Call unimplemented CreateVariable with {} {}", type, value);

        switch (type) {
            case "int":
            default:
                logger.debug("[LUA] Call CreateVariable with unsupported type {} and value {}", type, value);
        }
        return 0;
    }

    public int SetVariableValue(int var1) {
        logger.debug("[LUA] Call unimplemented SetVariableValue with {}", var1);

        return 0;
    }

    public int GetVariableValue(int var1) {
        logger.debug("[LUA] Call unimplemented GetVariableValue with {}", var1);

        return 0;
    }

    public int GetEntityType(int entityId) {
        logger.debug("[LUA] Call GetEntityType with {}", entityId);
        var entity = getSceneScriptManager().getScene().getEntityById(entityId);
        if (entity == null) {
            return EntityType.None.getValue();
        }

        return entity.getEntityType().getValue();
    }

    public int GetSeaLampActivityPhase() {
        logger.debug("[LUA] Call unimplemented GetSeaLampActivityPhase");

        return 0;
    }

    public long GetServerTimeByWeek() {
        logger.debug("[LUA] Call GetServerTimeByWeek");
        return Calendar.getInstance().get(Calendar.DAY_OF_WEEK);
    }

    public int LockForce(int force) {
        logger.debug("[LUA] Call LockForce {}", force);
        getSceneScriptManager().getScene().lockForce(force);
        return 0;
    }

    public int GetMonsterID(int var1) {

        return 0;
    }

    public int SetGadgetState(int gadgetState) {
        logger.debug("[LUA] Call SetGadgetState with {}", gadgetState);
        EntityGadget gadget = getCurrentEntityGadget();
        if (gadget == null) return -1;

        gadget.updateState(gadgetState);
        return 0;
    }

    public int GetGadgetState(int gadgetState) {
        logger.debug("[LUA] Call GetGadgetState with {}", gadgetState);
        EntityGadget gadget = getCurrentEntityGadget();
        if (gadget == null) return -1;

        return gadget.getState();
    }

    public int ResetGadgetState(int gadgetState) {
        logger.debug("[LUA] Call ResetGadgetState with {}", gadgetState);
        EntityGadget gadget = getCurrentEntityGadget();
        if (gadget == null) return -1;

        gadget.getPosition().set(gadget.getBornPos());
        gadget.getRotation().set(gadget.getBornRot());
        gadget.setStartValue(0);
        gadget.setStopValue(0);
        gadget.updateState(gadgetState);
        return 0;
    }

    public int SetGearStartValue(int startValue) {
        logger.debug("[LUA] Call SetGearStartValue with {}", startValue);
        EntityGadget gadget = getCurrentEntityGadget();
        if (gadget == null) return -1;

        gadget.setStartValue(startValue);
        return 0;
    }

    public int GetGearStartValue() {
        logger.debug("[LUA] Call GetGearStartValue");
        EntityGadget gadget = getCurrentEntityGadget();
        if (gadget == null) return -1;

        return gadget.getStartValue();
    }

    public int SetGearStopValue(int stopValue) {
        logger.debug("[LUA] Call SetGearStopValue with {}", stopValue);
        EntityGadget gadget = getCurrentEntityGadget();
        if (gadget == null) return -1;

        gadget.setStopValue(stopValue);
        return 0;
    }

    public int GetGearStopValue() {
        logger.debug("[LUA] Call GetGearStopValue");
        EntityGadget gadget = getCurrentEntityGadget();
        if (gadget == null) return -1;

        return gadget.getStopValue();
    }

    public int GetGadgetStateBeginTime() {
        logger.debug("[LUA] Call GetGadgetStateBeginTime");
        EntityGadget gadget = getCurrentEntityGadget();
        if (gadget == null) return -1;

        return gadget.getTicksSinceChange();
    }

    public int GetContextGadgetConfigId() {
        logger.debug("[LUA] Call GetContextGadgetConfigId");
        EntityGadget gadget = getCurrentEntityGadget();
        if (gadget == null) return -1;

        return gadget.getConfigId();
    }

    public int DropSubfield(LuaTable table) {
        logger.debug("[LUA] Call DropSubfield with {}", printTable(table));
        String subfield_name = table.get("subfield_name").toString();
        var entity = getCurrentEntity();
        if (!entity.isPresent()) return -1;

        entity.get().dropSubfield(subfield_name);

        return -1;
    }

    public int[] GetGatherConfigIdList() {
        logger.debug("[LUA] Call GetGatherConfigIdList");
        EntityGadget gadget = getCurrentEntityGadget();

        var children = gadget.getChildren();

        int[] configIds = new int[children.size()];
        for (int i = 0; i < children.size(); i++) {
            configIds[i] = children.get(i).getConfigId();
        }

        return configIds;
    }
	
	public int CreateMonsterByConfigIdByPos(int configId, LuaTable bornPos, LuaTable face) {
		logger.debug("[LUA] Call CreateMonsterByConfigIdByPos with {}, {}, {}", configId, bornPos, face);

		var currentGroup = this.getCurrentGroup();
		if (currentGroup.isEmpty()) {
			logger.warn("[LUA] CreateMonsterByConfigIdByPos failed: no current group for config {}", configId);
			return 1;
		}

		Position pos = luaTableToPositionOrNull(bornPos);
		Position rot = luaTableToPositionOrNull(face);

		EntityMonster entity =
				this.getSceneScriptManager()
						.createMonsterByConfigIdByPos(currentGroup.get(), configId, pos, rot);

		if (entity == null) {
			logger.warn(
					"[LUA] CreateMonsterByConfigIdByPos failed for group {}, config {}",
					currentGroup.get().id,
					configId);
			return 2;
		}

		this.getSceneScriptManager().addEntity(entity);
		return 0;
	}

	private Position luaTableToPositionOrNull(LuaTable table) {
		if (table == null) {
			return null;
		}

		return new Position(
				table.get("x").tofloat(),
				table.get("y").tofloat(),
				table.get("z").tofloat());
	}
	
	private boolean shouldBlockScriptWeather(int weatherId) {
		var scriptManager = this.sceneScriptManager.getIfExists();
		if (scriptManager == null || scriptManager.getScene() == null) {
			return false;
		}

		// Scene 3 = main open world. Weather 4014 is the unwanted Chasm/Sumeru script weather.

		return scriptManager.getScene().getId() == 3 && weatherId == 4014;
	}

	private void forceDefaultWeatherForScenePlayers() {
		var scriptManager = this.sceneScriptManager.getIfExists();
		if (scriptManager == null || scriptManager.getScene() == null) {
			return;
		}

		scriptManager.getScene().getPlayers()
				.forEach(player -> player.setWeather(0, ClimateType.CLIMATE_SUNNY));
	}
	
	public int GetDeathZoneStatus() {
		logger.debug("[LUA] Call fallback GetDeathZoneStatus");
		return 0;
	}

	public int GetDeathZoneStatus(int configId) {
		logger.debug("[LUA] Call fallback GetDeathZoneStatus with {}", configId);
		return 0;
	}

	public int GetDeathZoneStatus(int groupId, int configId) {
		logger.debug("[LUA] Call fallback GetDeathZoneStatus with {},{}", groupId, configId);
		return 0;
	}

	public int GetSceneOwnerUid() {
		var scriptManager = this.sceneScriptManager.getIfExists();
		if (scriptManager == null || scriptManager.getScene() == null || scriptManager.getScene().getHost() == null) {
			return 0;
		}

		return scriptManager.getScene().getHost().getUid();
	}

	public int SetPlayerEyePoint(int[] uidList, int groupId, int configId, int duration) {
		logger.debug(
				"[LUA] Call fallback SetPlayerEyePoint with groupId={}, configId={}, duration={}",
				groupId,
				configId,
				duration);
		return 0;
	}

	public int SetPlayerEyePoint(int uid, int groupId, int configId, int duration) {
		logger.debug(
				"[LUA] Call fallback SetPlayerEyePoint with uid={}, groupId={}, configId={}, duration={}",
				uid,
				groupId,
				configId,
				duration);
		return 0;
	}

	public int TrySetPlayerEyePoint(int[] uidList, int groupId, int configId, int duration) {
		logger.debug(
				"[LUA] Call fallback TrySetPlayerEyePoint with groupId={}, configId={}, duration={}",
				groupId,
				configId,
				duration);
		return 0;
	}

	/** Region form used by some boss arenas (small region, big region, ...): a camera hint only, accepted as a no-op. */
	public int TrySetPlayerEyePoint(LuaTable smallRegion, LuaTable bigRegion, int duration, LuaTable params) {
		logger.debug("[LUA] Call fallback TrySetPlayerEyePoint with region tables");
		return 0;
	}

	public int TrySetPlayerEyePoint(int uid, int groupId, int configId, int duration) {
		logger.debug(
				"[LUA] Call fallback TrySetPlayerEyePoint with uid={}, groupId={}, configId={}, duration={}",
				uid,
				groupId,
				configId,
				duration);
		return 0;
	}

	public int SetPlayerGroupVisionType(int[] uidList, int[] visionTypeList) {
		logger.debug("[LUA] Call fallback SetPlayerGroupVisionType");
		return 0;
	}

	public int SetPlayerGroupVisionType(int[] uidList, int visionType) {
		logger.debug("[LUA] Call fallback SetPlayerGroupVisionType with visionType={}", visionType);
		return 0;
	}
}