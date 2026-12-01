package emu.grasscutter.scripts;

import static emu.grasscutter.GameConstants.ENTITY_ID_BIT_SHIFT;
import static emu.grasscutter.scripts.constants.EventType.EVENT_TIMER_EVENT;

import com.github.davidmoten.rtreemulti.RTree;
import com.github.davidmoten.rtreemulti.geometry.Geometry;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.server.Grid;
import emu.grasscutter.game.dungeons.challenge.WorldChallenge;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.entity.*;
import emu.grasscutter.game.entity.gadget.platform.BaseRoute;
import emu.grasscutter.game.props.EntityIdType;
import emu.grasscutter.game.props.EntityType;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.*;
import emu.grasscutter.game.world.*;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.net.proto.VisionTypeOuterClass;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.constants.ScriptGadgetState;
import emu.grasscutter.scripts.data.*;
import emu.grasscutter.scripts.service.*;
import emu.grasscutter.server.event.game.SceneMetaLoadEvent;
import emu.grasscutter.server.packet.send.PacketGroupSuiteNotify;
import emu.grasscutter.utils.*;
import io.netty.util.concurrent.FastThreadLocalThread;
import it.unimi.dsi.fastutil.ints.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import javax.annotation.*;
import kotlin.Pair;
import lombok.val;
import org.luaj.vm2.*;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

public class SceneScriptManager {
    private static final int COMBAT_CHALLENGE_STARTER = 70350082;

    private enum GlidingCourse {
        LICENSE(133001244, 48002, 244200, 6),
        MONDSTADT_FIRST(133004148, 42702, 148200, 12),
        MONDSTADT_SECOND(133004149, 42705, 149200, 21);

        final int groupId;
        final int questId;
        final int startRegion;
        final int ringCount;

        GlidingCourse(int groupId, int questId, int startRegion, int ringCount) {
            this.groupId = groupId;
            this.questId = questId;
            this.startRegion = startRegion;
            this.ringCount = ringCount;
        }

        static GlidingCourse forGroup(int groupId) {
            return switch (groupId) {
                case 133001244 -> LICENSE;
                case 133004148 -> MONDSTADT_FIRST;
                case 133004149 -> MONDSTADT_SECOND;
                default -> null;
            };
        }
    }

    private WorldChallenge lastGlidingChallenge;
    private Map<Integer, Position> lastGlidingPositions = Map.of();
    private CompletableFuture<Void> examRingEvents = CompletableFuture.completedFuture(null);
    private final Scene scene;
    private final Map<String, Integer> variables;
    private SceneMeta meta;
    private boolean isInit;
    private boolean noCacheGroupGridsToDisk;

    private record PendingCutscene(int groupId, int cutsceneId, long deadlineNanos) {}

    private final AtomicReference<PendingCutscene> pendingCutscene = new AtomicReference<>();

    private final Map<String, SceneTimeAxis> timeAxis = new ConcurrentHashMap<>();

    /** current triggers controlled by RefreshGroup */
    private final Map<Integer, Set<SceneTrigger>> currentTriggers;

    private final Set<SceneTrigger> ongoingTriggers;
    private final Map<String, Set<SceneTrigger>> triggersByGroupScene;
    private final Map<Pair<Integer, String>, GroupTimer> activeGroupTimers;
    private final Map<Integer, SealBattle> sealBattles = new ConcurrentHashMap<>();

    private record SealBattle(
            int groupId, int gadgetId, int entityId, int remainingKills, long deadline) {
        SealBattle countKill() {
            return new SealBattle(groupId, gadgetId, entityId, remainingKills - 1, deadline);
        }
    }

    private final Map<String, AtomicInteger> triggerInvocations;
    private final Map<Integer, EntityRegion> regions; // <EntityId-Region>
    private final Map<Integer, SceneGroup> sceneGroups;
    private final Map<Integer, SceneGroupInstance> sceneGroupsInstances;
    private final Map<Integer, SceneGroupInstance> cachedSceneGroupsInstances;
    private ScriptMonsterTideService scriptMonsterTideService;
    private ScriptMonsterSpawnService scriptMonsterSpawnService;
    /** blockid - loaded groupSet */
    private final Map<Integer, Set<SceneGroup>> loadedGroupSetPerBlock;

    private static final Int2ObjectMap<List<Grid>> groupGridsCache = new Int2ObjectOpenHashMap<>();
    public static final ExecutorService eventExecutor;

    static {
        eventExecutor =
                new ThreadPoolExecutor(
                        4,
                        4,
                        60,
                        TimeUnit.SECONDS,
                        new LinkedBlockingDeque<>(10000),
                        FastThreadLocalThread::new,
                        new ThreadPoolExecutor.AbortPolicy());
    }

    public SceneScriptManager(Scene scene) {
        this.scene = scene;
        this.currentTriggers = new ConcurrentHashMap<>();
        this.ongoingTriggers = ConcurrentHashMap.newKeySet();
        this.triggersByGroupScene = new ConcurrentHashMap<>();
        this.activeGroupTimers = new ConcurrentHashMap<>();
        this.triggerInvocations = new ConcurrentHashMap<>();

        this.regions = new ConcurrentHashMap<>();
        this.variables = new ConcurrentHashMap<>();
        this.sceneGroups = new ConcurrentHashMap<>();
        this.sceneGroupsInstances = new ConcurrentHashMap<>();
        this.cachedSceneGroupsInstances = new ConcurrentHashMap<>();
        this.scriptMonsterSpawnService = new ScriptMonsterSpawnService(this);
        this.loadedGroupSetPerBlock = new ConcurrentHashMap<>();

        // TEMPORARY
        if (this.getScene().getId() < 10
                && !Grasscutter.getConfig().server.game.enableScriptInBigWorld) {
            return;
        }

        // Create
        new Thread(this::init).start();
    }

    public Scene getScene() {
        return scene;
    }

    public SceneConfig getConfig() {
        for (int i = 0; i < 10; ++i) {
            if (this.isInit) {
                return this.meta.config;
            }
            Utils.sleep(100);
        }
        return null;
    }

    public Map<Integer, SceneBlock> getBlocks() {
        if (this.meta == null) {
            return null;
        }

        return meta.blocks;
    }

    @Nullable public Map<String, Integer> getVariables(int group_id) {
        if (this.getCachedGroupInstanceById(group_id) == null) return Collections.emptyMap();
        return getCachedGroupInstanceById(group_id).getCachedVariables();
    }

    public Set<SceneTrigger> getTriggersByEvent(int eventId) {
        return currentTriggers.computeIfAbsent(eventId, e -> ConcurrentHashMap.newKeySet());
    }

    public void awaitDungeonCutscene(int groupId, int cutsceneId, int timeoutSeconds) {
        if (scene.getDungeonManager() != null && timeoutSeconds > 0
                && getTriggersByEvent(EventType.EVENT_CUTSCENE_END).stream()
                        .anyMatch(trigger -> trigger.getCurrentGroup().id == groupId)) {
            pendingCutscene.set(new PendingCutscene(
                    groupId, cutsceneId, System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)));
        }
    }

    public void finishDungeonCutscene() {
        var cutscene = pendingCutscene.getAndSet(null);
        if (cutscene != null && System.nanoTime() - cutscene.deadlineNanos() < 0) {
            callEvent(new ScriptArgs(cutscene.groupId(), EventType.EVENT_CUTSCENE_END, cutscene.cutsceneId())
                    .setEventSource(cutscene.cutsceneId()));
        }
    }

    public int getTriggerCount() {
        return currentTriggers.size();
    }

    public void registerTrigger(List<SceneTrigger> triggers) {
        triggers.forEach(this::registerTrigger);
    }

    public void registerTrigger(SceneTrigger trigger) {
        this.triggerInvocations.put(trigger.getName(), new AtomicInteger(0));
        this.getTriggersByEvent(trigger.getEvent()).add(trigger);
        Grasscutter.getLogger()
                .trace(
                        "Registered trigger {} from group {}", trigger.getName(), trigger.getCurrentGroup().id);
    }

    public void deregisterTrigger(List<SceneTrigger> triggers) {
        triggers.forEach(this::deregisterTrigger);
    }

    public void deregisterTrigger(SceneTrigger trigger) {
        this.getTriggersByEvent(trigger.getEvent()).remove(trigger);
        Grasscutter.getLogger()
                .trace(
                        "deregistered trigger {} from group {}",
                        trigger.getName(),
                        trigger.getCurrentGroup().id);
    }

    public void resetTriggers(int eventId) {
        currentTriggers.put(eventId, ConcurrentHashMap.newKeySet());
    }

    public void resetTriggersForGroupSuite(SceneGroup group, int suiteIndex) {
        Grasscutter.getLogger().debug("reset triggers for group {} suite {}", group.id, suiteIndex);
        var suite = group.getSuiteByIndex(suiteIndex);
        if (suite == null) {
            Grasscutter.getLogger()
                    .warn(
                            "Trying to load null suite Triggers for group {} with suiteindex {}",
                            group.id,
                            suiteIndex);
            return;
        }

        var groupSceneTriggers = triggersByGroupScene.get(group.id + "_" + suiteIndex);
        if (groupSceneTriggers == null) {
            groupSceneTriggers = new HashSet<>();
        }

        if (!groupSceneTriggers.isEmpty()) {
            for (var trigger : groupSceneTriggers) {
                currentTriggers.get(trigger.getEvent()).remove(trigger);
            }
            groupSceneTriggers.clear();
        }

        if (!suite.sceneTriggers.isEmpty()) {
            groupSceneTriggers.addAll(suite.sceneTriggers);
            for (var trigger : groupSceneTriggers) {
                registerTrigger(trigger);
                /*this.currentTriggers.computeIfAbsent(trigger.event, k -> ConcurrentHashMap.newKeySet())
                .add(trigger);*/
            }
        }
        triggersByGroupScene.put(group.id + "_" + suiteIndex, groupSceneTriggers);
    }

    private static final int BOREAS_ARENA_GROUP = 133002259;
    private static final int BOREAS_STORY_SUITE = 1;
    private static final int BOREAS_WEEKLY_SUITE = 4;
    private static final int BOREAS_STORY_MONSTER = 913;
    private static final List<Integer> BOREAS_STORY_ARENA_GADGETS = List.of(2222, 2223, 2238);
    private static final int BOREAS_WEEKLY_SWORD = 2299;
    private static final int BOREAS_QUEST_FIGHT = 45405;
    private static final int BOREAS_QUEST_EPILOGUE = 45406;

    public void refreshGroup(SceneGroupInstance groupInstance) {
        if (groupInstance == null || groupInstance.getLuaGroup().suites == null) {
            return;
        }
        // for (int i = 1; i<= group.suites.size();i++){
        // refreshGroup(group, i);
        refreshGroup(
                groupInstance, groupInstance.getActiveSuiteId(), false); // Refresh the last group triggers
        // }
    }

    public int refreshGroup(
            SceneGroupInstance groupInstance, int suiteIndex, boolean excludePrevSuite) {
        return this.refreshGroup(groupInstance, suiteIndex, excludePrevSuite, null);
    }

    public int refreshGroup(
            SceneGroupInstance groupInstance,
            int suiteIndex,
            boolean excludePrevSuite,
            List<GameEntity> entitiesAdded) {
        SceneGroup group = groupInstance.getLuaGroup();
        if (suiteIndex == 0) {
            if (excludePrevSuite) {
                suiteIndex = group.findInitSuiteIndex(groupInstance.getActiveSuiteId());
            } else suiteIndex = group.findInitSuiteIndex(0);
        }
        if (suiteIndex == 0) return 0;

        if (group.id == BOREAS_ARENA_GROUP) {
            var epilogue = scene.getHost().getQuestManager().getQuestById(BOREAS_QUEST_EPILOGUE);
            if (epilogue != null && epilogue.getState() == QuestState.QUEST_STATE_FINISHED) {
                suiteIndex = BOREAS_WEEKLY_SUITE;
            }
            if (suiteIndex != BOREAS_STORY_SUITE
                    && groupInstance.getActiveSuiteId() == BOREAS_STORY_SUITE) {
                cancelGroupTimerEvent(group.id, "Prepare");
                removeBoreasStoryEntity(group.id, BOREAS_STORY_MONSTER);
                for (int configId : BOREAS_STORY_ARENA_GADGETS) {
                    removeBoreasStoryEntity(group.id, configId);
                }
            }
        }

        var suiteData = group.getSuiteByIndex(suiteIndex);
        if (suiteData == null) {
            Grasscutter.getLogger().warn("Group {} suite {} not found", group.id, suiteIndex);
            group.setLoaded(false);
            group.load(this.scene.getId());
            suiteData = group.getSuiteByIndex(suiteIndex);
            if (suiteData == null) {
                return 0;
            }
            Grasscutter.getLogger()
                    .error("Group {} suite {} nvm, I found it. This is BAD", group.id, suiteIndex);
        }

        int prevSuiteIndex = groupInstance.getActiveSuiteId();
        boolean waitForOne = false;
        SceneSuite prevSuiteData = null;
        if (prevSuiteIndex != 0) {
            prevSuiteData = group.getSuiteByIndex(prevSuiteIndex);
            if (prevSuiteData != null) {
                if (prevSuiteData.ban_refresh && !suiteData.ban_refresh) {
                    waitForOne = true;
                }
            }
        }

        if (waitForOne
                && (groupInstance.getTargetSuiteId() == 0
                        || prevSuiteIndex != groupInstance.getTargetSuiteId())) {
            groupInstance.setTargetSuiteId(suiteIndex);
            Grasscutter.getLogger()
                    .debug("Group {} suite {} wating one more refresh", group.id, suiteIndex);
            return 0;
        }

        groupInstance.setTargetSuiteId(0);

        if (prevSuiteData != null) {
            removeGroupSuite(group, prevSuiteData);
        } // Remove old group suite

        this.addGroupSuite(groupInstance, suiteData, entitiesAdded);

        // refreshGroup may be called by a trigger.
        // If that trigger has been refreshed, ensure it does not get
        // deregistered anyway when the trigger completes its invocation.
        for (var triggerSet : currentTriggers.values()) {
            var toSave = new HashSet<SceneTrigger>(triggerSet);
            toSave.retainAll(ongoingTriggers);
            toSave.forEach(t -> t.setPreserved(true));
        }

        // Refesh variables here
        group.variables.forEach(
                variable -> {
                    if (!variable.no_refresh)
                        groupInstance.getCachedVariables().put(variable.name, variable.value);
                });

        groupInstance.setActiveSuiteId(suiteIndex);
        groupInstance.setLastTimeRefreshed(getScene().getWorld().getGameTime());

        // Call EVENT_GROUP_REFRESH for any action trigger waiting for it
        callEvent(new ScriptArgs(groupInstance.getGroupId(), EventType.EVENT_GROUP_REFRESH));

        return suiteIndex;
    }

    public boolean refreshGroupSuite(int groupId, int suiteId) {
        var targetGroupInstance = getGroupInstanceById(groupId);
        if (targetGroupInstance == null) {
            getGroupById(
                    groupId); // Load the group, this ensures an instance is created and the if neccesary
            // unloaded, but the suite data is stored
            targetGroupInstance = getGroupInstanceById(groupId);
            Grasscutter.getLogger()
                    .debug(
                            "Tried to refresh group suite {} in an unloaded and uncached group {} in scene {}.",
                            suiteId,
                            groupId,
                            getScene().getId());
            if (targetGroupInstance == null) return false;
        }
        Grasscutter.getLogger().debug("Refreshing group {} suite {}", groupId, suiteId);
        suiteId =
                refreshGroup(
                        targetGroupInstance,
                        suiteId,
                        false); // If suiteId is zero, the value of suiteId changes
        scene.broadcastPacket(new PacketGroupSuiteNotify(groupId, suiteId));

        return true;
    }

    public boolean refreshGroupSuite(int groupId, int suiteId, GameQuest quest) {
        var result = refreshGroupSuite(groupId, suiteId);
        if (suiteId != 0 && quest != null) {
            quest
                    .getMainQuest()
                    .getQuestGroupSuites()
                    .add(
                            QuestGroupSuite.of().scene(getScene().getId()).group(groupId).suite(suiteId).build());
        }

        return result;
    }

    public boolean refreshGroupMonster(int groupId) {
        var groupInstance = getGroupInstanceById(groupId);
        if (groupInstance == null) {
            Grasscutter.getLogger()
                    .warn(
                            "trying to refesh monster group in unloaded and uncached group {} in scene {}",
                            groupId,
                            getScene().getId());
            return false;
        }

        var group = groupInstance.getLuaGroup();
		var monstersToSpawn =
				group.monsters
						.values()
						.stream()
						.filter(
								monster -> {
									var existingEntity =
											scene.getEntityByConfigId(
													monster.config_id,
													groupId);

									if (existingEntity != null
											&& existingEntity.getGroupId()
													== group.id) {
										return false;
									}

									return !this.isDefeatedDailyTaskMonster(
											groupId,
											monster.config_id);
								})
                        .map(mob -> createMonster(group.id, group.block_id, mob))
                        .toList(); // TODO check if it interferes with bigworld or anything else
        this.addEntities(monstersToSpawn);

        return true;
    }

    public EntityRegion getRegionById(int id) {
        return regions.get(id);
    }

    public void registerRegion(EntityRegion region) {
        regions.put(region.getId(), region);
        Grasscutter.getLogger()
                .trace(
                        "Registered region {} from group {}",
                        region.getMetaRegion().config_id,
                        region.getGroupId());
    }

    public void registerRegionInGroupSuite(SceneGroup group, SceneSuite suite) {
        suite.sceneRegions.stream()
                .map(region -> new EntityRegion(this.getScene(), region))
                .forEach(this::registerRegion);
    }

    public synchronized void deregisterRegion(SceneRegion region) {
        this.regions.values().stream()
                .filter(r -> r.getMetaRegion().equals(region))
                .findFirst()
                .ifPresent(entityRegion -> this.regions.remove(entityRegion.getId()));
    }

    public Map<Integer, Set<SceneGroup>> getLoadedGroupSetPerBlock() {
        return loadedGroupSetPerBlock;
    }

    // TODO optimize
    public SceneGroup getGroupById(int groupId) {
        for (var block : getBlocks().values()) {
            this.getScene().loadBlock(block);

            var group = block.groups.get(groupId);
            if (group == null) {
                continue;
            }

            if (!this.sceneGroupsInstances.containsKey(groupId)) {
                this.getScene().onLoadGroup(List.of(group));
                this.getScene().onRegisterGroups();
            }
            return group;
        }
        return null;
    }

    public SceneGroupInstance getGroupInstanceById(int groupId) {
        return sceneGroupsInstances.getOrDefault(groupId, null);
    }

    public Map<Integer, SceneGroupInstance> getCachedGroupInstances() {
        return cachedSceneGroupsInstances;
    }

    public SceneGroupInstance getCachedGroupInstanceById(int groupId) {
        var instance = cachedSceneGroupsInstances.getOrDefault(groupId, null);
        if (instance == null) {
            instance = DatabaseHelper.loadGroupInstance(groupId, scene.getWorld().getHost());
            if (instance != null) {
                cachedSceneGroupsInstances.put(groupId, instance);
                this.cachedSceneGroupsInstances.get(groupId).setCached(false);
                this.cachedSceneGroupsInstances.get(groupId).setLuaGroup(getGroupById(groupId));
            }
        }

        return instance;
    }

    private static void addGridPositionToMap(
            Map<GridPosition, Set<Integer>> map, int group_id, int vision_level, Position position) {
        // Convert position to grid position
        GridPosition gridPos;
        int width = Grasscutter.getConfig().server.game.visionOptions[vision_level].gridWidth;
        gridPos =
                new GridPosition((int) (position.getX() / width), (int) (position.getZ() / width), width);

        Set<Integer> groups = map.getOrDefault(gridPos, new HashSet<>());
        groups.add(group_id);
        map.put(gridPos, groups);
    }

    private static int getGadgetVisionLevel(int gadget_id) {
        var gadget = GameData.getGadgetDataMap().get(gadget_id);
        if (gadget == null || gadget.getVisionLevel() == null) return 0;

        var visionOptions = Grasscutter.getConfig().server.game.visionOptions;
        for (int i = 0; i < visionOptions.length; i++)
            if (visionOptions[i].name.compareTo(gadget.getVisionLevel()) == 0) {
                return i;
            }

        return 0;
    }

    private void init() {
        var event = new SceneMetaLoadEvent(getScene());
        event.call();

        if (event.isOverride()) {
            // Group grids should not be cached to disk when a scene
            // group override is in effect. Otherwise, when the server
            // next runs without that override, the cached content
            // will not make sense.
            noCacheGroupGridsToDisk = true;
        }

        var meta = ScriptLoader.getSceneMeta(getScene().getId());
        if (meta == null) {
            return;
        }
        this.meta = meta;

        // TEMP
        this.isInit = true;
    }

    public List<Grid> getGroupGrids() {
        int sceneId = scene.getId();
        if (groupGridsCache.containsKey(sceneId) && groupGridsCache.get(sceneId) != null) {
            Grasscutter.getLogger().trace("Hit cache for scene {}", sceneId);
            return groupGridsCache.get(sceneId);
        } else {
            var path = FileUtils.getCachePath("scene" + sceneId + "_grid.json");
            var sceneScripts = FileUtils.getScriptPath("Scene/" + sceneId).toFile();
            if (path.toFile().isFile()
                    && path.toFile().lastModified() >= sceneScripts.lastModified()
                    && !Grasscutter.config.server.game.cacheSceneEntitiesEveryRun
                    && !noCacheGroupGridsToDisk) {
                try {
                    var groupGrids = JsonUtils.loadToList(path, Grid.class);
                    groupGridsCache.put(sceneId, groupGrids);
                    if (groupGrids != null) return groupGrids;
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }

            // otherwise generate the grids
            List<Map<GridPosition, Set<Integer>>> groupPositions = new ArrayList<>();
            for (int i = 0; i < 6; i++) groupPositions.add(new HashMap<>());

            var visionOptions = Grasscutter.config.server.game.visionOptions;
            meta.blocks
                    .values()
                    .forEach(
                            block -> {
                                block.load(sceneId, meta.context);
                                block.groups.values().stream()
                                        .filter(g -> !g.dynamic_load)
                                        .forEach(
                                                group -> {
                                                    group.load(this.scene.getId());

                                                    // Add all entities here
                                                    Set<Integer> vision_levels = new HashSet<>();

                                                    if (group.monsters != null) {
                                                        group
                                                                .monsters
                                                                .values()
                                                                .forEach(
                                                                        m -> {
                                                                            addGridPositionToMap(
                                                                                    groupPositions.get(m.vision_level),
                                                                                    group.id,
                                                                                    m.vision_level,
                                                                                    m.pos);
                                                                            vision_levels.add(m.vision_level);
                                                                        });
                                                    } else {
                                                        Grasscutter.getLogger()
                                                                .error("group.monsters null for group {}", group.id);
                                                    }
                                                    if (group.gadgets != null) {
                                                        group
                                                                .gadgets
                                                                .values()
                                                                .forEach(
                                                                        g -> {
                                                                            int vision_level =
                                                                                    Math.max(
                                                                                            getGadgetVisionLevel(g.gadget_id), g.vision_level);
                                                                            addGridPositionToMap(
                                                                                    groupPositions.get(vision_level),
                                                                                    group.id,
                                                                                    vision_level,
                                                                                    g.pos);
                                                                            vision_levels.add(vision_level);
                                                                        });
                                                    } else {
                                                        Grasscutter.getLogger()
                                                                .error("group.gadgets null for group {}", group.id);
                                                    }

                                                    if (group.npcs != null) {
                                                        group
                                                                .npcs
                                                                .values()
                                                                .forEach(
                                                                        n ->
                                                                                addGridPositionToMap(
                                                                                        groupPositions.get(n.vision_level),
                                                                                        group.id,
                                                                                        n.vision_level,
                                                                                        n.pos));
                                                    } else {
                                                        Grasscutter.getLogger().error("group.npcs null for group {}", group.id);
                                                    }

                                                    if (group.regions != null) {
                                                        group
                                                                .regions
                                                                .values()
                                                                .forEach(
                                                                        r ->
                                                                                addGridPositionToMap(
                                                                                        groupPositions.get(0), group.id, 0, r.pos));
                                                    } else {
                                                        Grasscutter.getLogger()
                                                                .error("group.regions null for group {}", group.id);
                                                    }

                                                    if (group.garbages != null && group.garbages.gadgets != null)
                                                        group.garbages.gadgets.forEach(
                                                                g ->
                                                                        addGridPositionToMap(
                                                                                groupPositions.get(g.vision_level),
                                                                                group.id,
                                                                                g.vision_level,
                                                                                g.pos));

                                                    int max_vision_level = -1;
                                                    if (!vision_levels.isEmpty()) {
                                                        for (int vision_level : vision_levels) {
                                                            if (max_vision_level == -1
                                                                    || visionOptions[max_vision_level].visionRange
                                                                            < visionOptions[vision_level].visionRange)
                                                                max_vision_level = vision_level;
                                                        }
                                                    }
                                                    if (max_vision_level == -1) max_vision_level = 0;

                                                    addGridPositionToMap(
                                                            groupPositions.get(max_vision_level),
                                                            group.id,
                                                            max_vision_level,
                                                            group.pos);
                                                });
                            });

            var groupGrids = new ArrayList<Grid>();
            for (int i = 0; i < 6; i++) {
                groupGrids.add(new Grid());
                groupGrids.get(i).grid = groupPositions.get(i);
            }
            groupGridsCache.put(scene.getId(), groupGrids);

            if (!noCacheGroupGridsToDisk) {
                try {
                    Files.createDirectories(path.getParent());
                } catch (IOException ignored) {
                }
                try (var file = new FileWriter(path.toFile())) {
                    file.write(JsonUtils.encode(groupGrids));
                    Grasscutter.getLogger().info("Scene {} saved grid file.", getScene().getId());
                } catch (Exception e) {
                    Grasscutter.getLogger()
                            .error("Scene {} unable to save grid file.", getScene().getId(), e);
                }
            }
            return groupGrids;
        }
    }

    public boolean isInit() {
        return isInit;
    }

    public void loadBlockFromScript(SceneBlock block) {
        block.load(scene.getId(), meta.context);
    }

    public void loadGroupFromScript(SceneGroup group) {
        group.load(getScene().getId());

        this.sceneGroups.put(group.id, group);
        if (this.getCachedGroupInstanceById(group.id) != null) {
            this.sceneGroupsInstances.put(group.id, this.cachedSceneGroupsInstances.get(group.id));
            this.cachedSceneGroupsInstances.get(group.id).setCached(false);
            this.cachedSceneGroupsInstances.get(group.id).setLuaGroup(group);
        } else {
            var instance = new SceneGroupInstance(group, getScene().getWorld().getHost());
            this.sceneGroupsInstances.put(group.id, instance);
            this.cachedSceneGroupsInstances.put(group.id, instance);
            this.cachedSceneGroupsInstances.get(group.id).setCached(false);
            this.cachedSceneGroupsInstances.get(group.id).setLuaGroup(group);
            instance.save(); // Save the instance
        }

        if (group.variables != null) {
            group.variables.forEach(
                    variable -> {
                        val variables = this.getVariables(group.id);
                        if (variables != null && !variables.containsKey(variable.name))
                            variables.put(variable.name, variable.value);
                    });
        }
    }

    public void unregisterGroup(SceneGroup group) {
        this.sceneGroups.remove(group.id);
        this.sceneGroupsInstances.values().removeIf(i -> i.getLuaGroup().equals(group));
        this.cachedSceneGroupsInstances.values().stream()
                .filter(i -> i.getLuaGroup().equals(group))
                .forEach(s -> s.setCached(true));
    }

    private static boolean crossesRing(SceneRegion ring, Position from, Position to) {
        if (from == null || from.equal3d(to) || ring.contains(from)) {
            return false;
        }
        float x = to.getX() - from.getX();
        float y = to.getY() - from.getY();
        float z = to.getZ() - from.getZ();
        float lengthSquared = x * x + y * y + z * z;
        // Ignore jumps from teleports and scene transitions.
        if (lengthSquared > 40 * 40) {
            return false;
        }
        float fraction = ((ring.pos.getX() - from.getX()) * x + (ring.pos.getY() - from.getY()) * y
                + (ring.pos.getZ() - from.getZ()) * z) / lengthSquared;
        fraction = Math.max(0, Math.min(1, fraction));
        return ring.contains(new Position(from.getX() + fraction * x,
                from.getY() + fraction * y, from.getZ() + fraction * z));
    }

    public void checkRegions() {
        var challenge = this.scene.getChallenge();
        var course = challenge != null && challenge.inProgress()
                ? GlidingCourse.forGroup(challenge.getGroup().id) : null;
        var previousGlidingPositions = challenge == lastGlidingChallenge ? lastGlidingPositions
                : Map.<Integer, Position>of();
        lastGlidingChallenge = course == null ? null : challenge;
        lastGlidingPositions = Map.of();
        if (course != null) {
            lastGlidingPositions = new HashMap<>();
            for (var player : this.scene.getPlayers()) {
                var avatar = player.getTeamManager().getCurrentAvatarEntity();
                if (this.scene.getEntities().containsKey(avatar.getId())) {
                    lastGlidingPositions.put(avatar.getId(), avatar.getPosition().clone());
                }
            }
        }
        if (this.regions.size() == 0) {
            return;
        }

        var crossedRings = new ArrayList<ScriptArgs>();
        for (var region : this.regions.values()) {
            var regionCourse = GlidingCourse.forGroup(region.getGroupId());
            boolean examRing = course != null && course == regionCourse
                    && region.getConfigId() > course.startRegion
                    && region.getConfigId() <= course.startRegion + course.ringCount;
            boolean examStart = regionCourse != null && region.getConfigId() == regionCourse.startRegion;
            // Amber can finish talking while the player is already inside the start region.
            if (examStart) {
                var quest = this.scene.getWorld().getHost().getQuestManager().getQuestById(regionCourse.questId);
                if ((challenge != null && challenge.inProgress())
                        || quest == null || quest.getState() != QuestState.QUEST_STATE_UNFINISHED) {
                    for (var id : region.getEntities()) {
                        region.removeEntity(id);
                    }
                    continue;
                }
            }
            var entities =
                    getScene().getEntities().values().stream()
                            .filter(e -> region.getMetaRegion().contains(e.getPosition()))
                            .toList();

            var entitiesIds = entities.stream().map(GameEntity::getId).toList();
            var enterEntities = new ArrayList<>(
                    entitiesIds.stream().filter(e -> !region.getEntities().contains(e)).toList());
            if (examRing) {
                lastGlidingPositions.forEach((id, position) -> {
                    if (!entitiesIds.contains(id) && !region.getEntities().contains(id)
                            && crossesRing(region.getMetaRegion(), previousGlidingPositions.get(id), position)) {
                        enterEntities.add(id);
                    }
                });
            }
            var leaveEntities =
                    region.getEntities().stream().filter(e -> !entitiesIds.contains(e)).toList();

            entities.forEach(region::addEntity);

            for (var targetId : enterEntities) {
                if (EntityIdType.toEntityType(targetId >> ENTITY_ID_BIT_SHIFT).getValue() == 19) continue;
                Grasscutter.getLogger()
                        .trace("Call EVENT_ENTER_REGION_{}", region.getMetaRegion().config_id);
                var event = new ScriptArgs(region.getGroupId(), EventType.EVENT_ENTER_REGION, region.getConfigId())
                        .setEventSource(EntityIdType.toEntityType(targetId >> ENTITY_ID_BIT_SHIFT).getValue())
                        .setSourceEntityId(region.getId())
                        .setTargetEntityId(targetId);
                if (examRing) {
                    crossedRings.add(event);
                } else {
                    this.callEvent(event);
                }
            }

            for (var entityId : region.getEntities()) {
                var entity = this.getScene().getEntityById(entityId);
                if (entity == null || !region.getMetaRegion().contains(entity.getPosition())) {
                    region.removeEntity(entityId);
                }
            }

            for (var targetId : leaveEntities) {
                if (EntityIdType.toEntityType(targetId >> ENTITY_ID_BIT_SHIFT).getValue() == 19) continue;
                this.callEvent(
                        new ScriptArgs(region.getGroupId(), EventType.EVENT_LEAVE_REGION, region.getConfigId())
                                .setEventSource(EntityIdType.toEntityType(targetId >> ENTITY_ID_BIT_SHIFT).getValue())
                                .setSourceEntityId(region.getId())
                                .setTargetEntityId(targetId));
            }
        }
        if (!crossedRings.isEmpty()) {
            crossedRings.sort(Comparator.comparingInt(event -> event.param1));
            examRingEvents = examRingEvents.handleAsync((ignored, failure) -> {
                if (this.scene.getChallenge() == challenge && challenge != null && challenge.inProgress()) {
                    crossedRings.forEach(this::realCallEvent);
                }
                return null;
            }, eventExecutor);
        }
    }

    public List<EntityGadget> getGadgetsInGroupSuite(
            SceneGroupInstance groupInstance, SceneSuite suite) {
        var group = groupInstance.getLuaGroup();
        return suite.sceneGadgets.stream()
                .filter(
                        m -> {
                            var entity = scene.getEntityByConfigId(m.config_id, group.id);
                            // SB-28: a one-off gather point (Oculi and other one-time pickups, which
                            // carry a point_type but no persistent flag) used to come back on every
                            // group reload, because a dead one-off only counted when it was also
                            // persistent. One-off gather points now stay collected.
                            return (entity == null || entity.getGroupId() != group.id)
                                    && (!m.isOneoff
                                            || (!m.persistent && m.point_type == 0)
                                            || !groupInstance.getDeadEntities().contains(m.config_id));
                        })
                .map(g -> createGadget(group.id, group.block_id, g, getGadgetSpawnState(groupInstance, g)))
                .filter(Objects::nonNull)
                .peek(g -> groupInstance.cacheGadgetState(g.getMetaGadget(), g.getState()))
                .toList();
    }

    private int getGadgetSpawnState(SceneGroupInstance group, SceneGadget gadget) {
        int state = group.getCachedGadgetState(gadget);
        if (gadget.gadget_id == COMBAT_CHALLENGE_STARTER && state == ScriptGadgetState.GearStart) {
            var challenge = scene.getChallenge();
            if (challenge == null || !challenge.inProgress() || challenge.getGroup().id != group.getGroupId()) {
                // A challenge in progress cannot be restored from a saved group.
                return gadget.state;
            }
        }
        return state;
    }

	private boolean isDefeatedDailyTaskMonster(int groupId, int configId) {
		if (this.scene == null
				|| this.scene.getWorld() == null) {
			return false;
		}

		Player host = this.scene.getWorld().getHost();

		if (host == null || host.getDailyTaskManager() == null) {
			return false;
		}

		return host.getDailyTaskManager().isDailyTaskMonsterDefeated(groupId, configId);
	}

	public List<EntityMonster> getMonstersInGroupSuite(SceneGroupInstance groupInstance, SceneSuite suite) {
		var group = groupInstance.getLuaGroup();

		return suite.sceneMonsters
				.stream()
				.filter(
						monster -> {
							var existingEntity =
									scene.getEntityByConfigId(
											monster.config_id,
											group.id);

							/*
							 * Do not create a duplicate while the original entity
							 * is still alive/present in the scene.
							 */
							if (existingEntity != null
									&& existingEntity.getGroupId()
											== group.id) {
								return false;
							}

							/*
							 * Daily commissions are non-respawning encounters.
							 *
							 * If this exact monster config has already contributed
							 * to today's commission progress, unloading/reloading
							 * the dynamic group must not recreate it.
							 *
							 * Ordinary overworld groups are unaffected.
							 */
							if (this.isDefeatedDailyTaskMonster(
									group.id,
									monster.config_id)) {
								Grasscutter.getLogger()
										.debug(
												"[DailyTask] Suppressing respawn "
														+ "of defeated commission monster "
														+ "group={}, config={}.",
												group.id,
												monster.config_id);

								return false;
							}

							return true;
						})
				.map(
						monster ->
								createMonster(
										group.id,
										group.block_id,
										monster))
				.filter(Objects::nonNull)
				.toList();
	}

    public void addGroupSuite(SceneGroupInstance groupInstance, SceneSuite suite) {
        this.addGroupSuite(groupInstance, suite, null);
    }

    public void addGroupSuite(
            SceneGroupInstance groupInstance, SceneSuite suite, List<GameEntity> entities) {
        // we added trigger first
        registerTrigger(suite.sceneTriggers);

        var group = groupInstance.getLuaGroup();
        var toCreate = new ArrayList<GameEntity>();
        toCreate.addAll(getGadgetsInGroupSuite(groupInstance, suite));
        toCreate.addAll(getMonstersInGroupSuite(groupInstance, suite));
        if (entities != null) entities.addAll(toCreate);
        else this.addEntities(toCreate);

        registerRegionInGroupSuite(group, suite);
    }

    public void refreshGroupSuite(SceneGroupInstance groupInstance, SceneSuite suite) {
        // we added trigger first
        registerTrigger(suite.sceneTriggers);

        var group = groupInstance.getLuaGroup();
        var toCreate = new ArrayList<GameEntity>();
        toCreate.addAll(getGadgetsInGroupSuite(groupInstance, suite));
        toCreate.addAll(getMonstersInGroupSuite(groupInstance, suite));
        addEntities(toCreate);

        registerRegionInGroupSuite(group, suite);
    }

    public void removeGroupSuite(SceneGroup group, SceneSuite suite) {
        deregisterTrigger(suite.sceneTriggers);
        removeMonstersInGroup(group, suite);
        removeGadgetsInGroup(group, suite);

        suite.sceneRegions.forEach(this::deregisterRegion);
    }

    public void killGroupSuite(SceneGroup group, SceneSuite suite) {
        deregisterTrigger(suite.sceneTriggers);

        killMonstersInGroup(group, suite);
        killGadgetsInGroup(group, suite);

        suite.sceneRegions.forEach(this::deregisterRegion);
    }

    public void startMonsterTideInGroup(
            String source, SceneGroup group, Integer[] ordersConfigId, int tideCount, int sceneLimit) {
        this.scriptMonsterTideService =
                new ScriptMonsterTideService(this, source, group, tideCount, sceneLimit, ordersConfigId);
    }

    public void unloadCurrentMonsterTide() {
        if (this.getScriptMonsterTideService() == null) {
            return;
        }
        this.getScriptMonsterTideService().unload();
    }

    public void spawnMonstersByConfigId(SceneGroup group, int configId, int delayTime) {
        // TODO delay
        var entity = scene.getEntityByConfigId(configId, group.id);
        if (entity != null && entity.getGroupId() == group.id) {
            Grasscutter.getLogger()
                    .debug("entity already exists failed in group {} with config {}", group.id, configId);
            return;
        }
        entity = createMonster(group.id, group.block_id, group.monsters.get(configId));
        if (entity != null) {
            getScene().addEntity(entity);
        } else {
            Grasscutter.getLogger()
                    .warn("failed to create entity with group {} and config {}", group.id, configId);
        }
    }
    // Events
    public Future<?> callEvent(int groupId, int eventType) {
        return callEvent(new ScriptArgs(groupId, eventType));
    }

    public Future<?> callEvent(@Nonnull ScriptArgs params) {
        return this.callEvent(params, null);
    }

    public Future<?> callEvent(@Nonnull ScriptArgs params, Runnable afterEvent) {
        /**
         * We use ThreadLocal to trans SceneScriptManager context to ScriptLib, to avoid eval script for
         * every groups' trigger in every scene instances. But when callEvent is called in a ScriptLib
         * func, it may cause NPE because the inner call cleans the ThreadLocal so that outer call could
         * not get it. e.g. CallEvent -> set -> ScriptLib.xxx -> CallEvent -> set -> remove -> NPE ->
         * (remove) So we use thread pool to clean the stack to avoid this new issue.
         */
        return eventExecutor.submit(() -> {
            this.realCallEvent(params);
            if (afterEvent != null) afterEvent.run();
        });
    }

    private void realCallEvent(@Nonnull ScriptArgs params) {
        try {
            ScriptLoader.getScriptLib().setSceneScriptManager(this);

            var eventType = params.type;
            var relevantTriggers =
                    switch (eventType) {
                        case EventType.EVENT_ENTER_REGION, EventType.EVENT_LEAVE_REGION -> this
                                .getTriggersByEvent(eventType)
                                .stream()
                                .filter(
                                        t ->
                                                (t.getName().length() <= 12
                                                                || t.getName().substring(13).equals(String.valueOf(params.param1)))
                                                        && (t.getSource().isEmpty()
                                                                || t.getSource().equals(params.getEventSource())))
                                .collect(Collectors.toSet());
                        default -> this.getTriggersByEvent(eventType).stream()
                                .filter(
                                        t -> params.getGroupId() == 0 || t.getCurrentGroup().id == params.getGroupId())
                                .filter(
                                        t -> (t.getSource().isEmpty() || t.getSource().equals(params.getEventSource())))
                                .collect(Collectors.toSet());
                    };

            for (SceneTrigger trigger : relevantTriggers) {
                handleEventForTrigger(params, trigger);
            }
        } catch (Throwable throwable) {
            Grasscutter.getLogger()
                    .error("Condition Trigger " + params.type + " triggered exception", throwable);
        } finally {
            // make sure it is removed
            ScriptLoader.getScriptLib().removeSceneScriptManager();
        }
    }

    private boolean handleEventForTrigger(ScriptArgs params, SceneTrigger trigger) {
        Grasscutter.getLogger()
                .trace("checking trigger {} for event {}", trigger.getName(), params.type);
        try {
            // setup execution
            ScriptLoader.getScriptLib().setCurrentGroup(trigger.currentGroup);
            ScriptLoader.getScriptLib().setCurrentCallParams(params);

            if (trigger.currentGroup.id == BOREAS_ARENA_GROUP
                    && params.type == EventType.EVENT_SELECT_OPTION
                    && params.param1 == BOREAS_WEEKLY_SWORD) {
                var instance = getGroupInstanceById(BOREAS_ARENA_GROUP);
                if (instance == null || instance.getActiveSuiteId() != BOREAS_WEEKLY_SUITE) return false;
            }
            if (evaluateTriggerCondition(trigger, params)) {
                callTrigger(trigger, params);
                return true;
            } else {
                Grasscutter.getLogger()
                        .trace("Condition Trigger {} returned false", trigger.getCondition());
            }
            // TODO some ret do not bool
            return false;
        } catch (Throwable ex) {
            Grasscutter.getLogger()
                    .error("Condition Trigger " + trigger.getName() + " triggered exception", ex);
            return false;
        } finally {
            ScriptLoader.getScriptLib().removeCurrentGroup();
        }
    }

    private boolean evaluateTriggerCondition(SceneTrigger trigger, ScriptArgs params) {
        Grasscutter.getLogger()
                .trace(
                        "Call Condition Trigger {}, [{},{},{}], source_eid {}, target_eid {}",
                        trigger.getCondition(),
                        params.param1,
                        params.param2,
                        params.param3,
                        params.source_eid,
                        params.target_eid);
        LuaValue ret = this.callScriptFunc(trigger.getCondition(), trigger.currentGroup, params);
        return ret.isboolean() && ret.checkboolean();
    }

    private void removeBoreasStoryEntity(int groupId, int configId) {
        var entity = scene.getEntityByConfigId(configId, groupId);
        if (entity != null) {
            scene.removeEntity(entity, VisionTypeOuterClass.VisionType.VisionType_VISION_REMOVE);
        }
    }

    private boolean isBoreasStoryPreparation(SceneTrigger trigger, ScriptArgs params) {
        return trigger.currentGroup.id == BOREAS_ARENA_GROUP
                && params.type == EVENT_TIMER_EVENT
                && "Prepare".equals(params.getEventSource());
    }

    private LuaValue spawnBoreasForQuest(SceneGroup group) {
        var fight = scene.getHost().getQuestManager().getQuestById(BOREAS_QUEST_FIGHT);
        var instance = getGroupInstanceById(group.id);
        if (instance != null && instance.getActiveSuiteId() == BOREAS_STORY_SUITE
                && fight != null && fight.getState() == QuestState.QUEST_STATE_UNFINISHED) {
            for (int configId : BOREAS_STORY_ARENA_GADGETS) {
                if (scene.getEntityByConfigId(configId, group.id) != null) continue;
                var placement = group.gadgets.get(configId);
                if (placement == null) continue;
                var gadget = createGadget(group.id, group.block_id, placement);
                if (gadget != null) scene.addEntity(gadget);
            }
            spawnMonstersByConfigId(group, BOREAS_STORY_MONSTER, 0);
        }
        return LuaValue.ZERO;
    }

    private void callTrigger(SceneTrigger trigger, ScriptArgs params) {
        // the SetGroupVariableValueByGroup in tower need the param to record the first stage time
        ongoingTriggers.add(trigger);
        var ret = isBoreasStoryPreparation(trigger, params)
                ? spawnBoreasForQuest(trigger.currentGroup)
                : this.callScriptFunc(trigger.getAction(), trigger.currentGroup, params);
        var invocationsCounter = triggerInvocations.get(trigger.getName());
        var invocations = invocationsCounter.incrementAndGet();
        Grasscutter.getLogger().trace("Call Action Trigger {}", trigger.getAction());

        var activeChallenge = scene.getChallenge();
        if (activeChallenge != null) {
            activeChallenge.onGroupTriggerDeath(trigger);
        }
        scene.onChallengeGroupTriggerDeath(trigger);

        if (trigger.getEvent() == EventType.EVENT_ENTER_REGION) {
            // Region config ids are only unique inside their group, so resolve the region that
            // actually fired (by entity id, or by this trigger's group) instead of the first
            // region anywhere in the scene that shares the config id.
            var region = this.getRegionById(params.source_eid);
            if (region == null) {
                int groupId = trigger.currentGroup != null ? trigger.currentGroup.id : params.group_id;
                region =
                        this.regions.values().stream()
                                .filter(p -> p.getConfigId() == params.param1 && p.getGroupId() == groupId)
                                .findFirst()
                                .orElse(null);
            }
            if (region != null) {
                var metaRegion = region.getMetaRegion();
                this.getScene().getPlayers().forEach(p -> p.onEnterRegion(metaRegion));
            }
        } else if (trigger.getEvent() == EventType.EVENT_LEAVE_REGION) {
            // The trigger action or challenge cleanup may have removed the source region.
            var region = this.getRegionById(params.source_eid);
            if (region != null) {
                this.getScene().getPlayers().forEach(p -> p.onLeaveRegion(region.getMetaRegion()));
            }
        }

        // Recurring gadget listeners also see changes to unrelated gadgets in the group.
        // Their actions can return a nonzero status to skip those changes.
        boolean recurringGadgetListener =
                trigger.getEvent() == EventType.EVENT_GADGET_STATE_CHANGE && trigger.getTrigger_count() == 0;
        // or the trigger should be preserved after a RefreshGroup call
        if (trigger.isPreserved()) {
            trigger.setPreserved(false);
        } else if (ret.isboolean() && !ret.checkboolean()
                || !recurringGadgetListener && ret.isint() && ret.checkint() != 0
                || trigger.getTrigger_count() > 0 && invocations >= trigger.getTrigger_count()) {
            deregisterTrigger(trigger);
        }
        ongoingTriggers.remove(trigger);
    }

    private LuaValue callScriptFunc(String funcName, SceneGroup group, ScriptArgs params) {
        LuaValue funcLua = null;
        if (funcName != null && !funcName.isEmpty()) {
            funcLua = (LuaValue) group.getBindings().get(funcName);
        }

        LuaValue ret = LuaValue.TRUE;

        if (funcLua != null) {
            LuaValue args = LuaValue.NIL;

            if (params != null) {
                args = CoerceJavaToLua.coerce(params);
            }

            var context = ScriptLoader.getScriptLibLua();
            if (params != null && params.getPlayerUid() > 0) {
                var fields = new LuaTable();
                fields.set("uid", params.getPlayerUid());
                var metatable = new LuaTable();
                metatable.set("__index", fields);
                context = new LuaUserdata(ScriptLoader.getScriptLib(), metatable);
            }
            ret = safetyCall(funcName, funcLua, args, group, context);
        }
        return ret;
    }

    public LuaValue safetyCall(String name, LuaValue func, LuaValue args, SceneGroup group) {
        return safetyCall(name, func, args, group, ScriptLoader.getScriptLibLua());
    }

    private LuaValue safetyCall(
            String name, LuaValue func, LuaValue args, SceneGroup group, LuaValue context) {
        try {
            return ScriptLoader.withBindings(group.getBindings(), () -> func.call(context, args));
        } catch (LuaError error) {
            ScriptLib.logger.error(
                    "[LUA] call trigger failed in group {} with {},{}", group.id, name, args, error);
            return LuaValue.valueOf(-1);
        }
    }

    public ScriptMonsterTideService getScriptMonsterTideService() {
        return scriptMonsterTideService;
    }

    public ScriptMonsterSpawnService getScriptMonsterSpawnService() {
        return scriptMonsterSpawnService;
    }

    public EntityGadget createGadget(int groupId, int blockId, SceneGadget g) {
        return createGadget(groupId, blockId, g, g.state);
    }

    public EntityGadget createGadget(int groupId, int blockId, SceneGadget g, int state) {
        if (g.isOneoff && g.persistent && g.boss_chest == null && scene.getSceneType() == SceneType.SCENE_WORLD) {
            var group = getGroupInstanceById(groupId);
            var gadgetData = GameData.getGadgetDataMap().get(g.gadget_id);
            if (group != null && gadgetData != null && gadgetData.getType() == EntityType.Chest
                    && (group.getCachedGadgetState(g) == ScriptGadgetState.ChestOpened
                            // Saves from before opened chests were recorded only list them as dead.
                            || group.getDeadEntities().contains(g.config_id))) {
                return null;
            }
        }
        if (g.isOneoff) {
            var hasEntity =
                    getScene().getEntities().values().stream()
                            .filter(e -> e instanceof EntityGadget)
                            .filter(e -> e.getGroupId() == g.group.id)
                            .filter(e -> e.getConfigId() == g.config_id)
                            .findFirst();
            if (hasEntity.isPresent()) {
                return null;
            }
        }
        EntityGadget entity = new EntityGadget(getScene(), g.gadget_id, g.pos);

        if (entity.getGadgetData() == null) {
            return null;
        }

        entity.setBlockId(blockId);
        entity.setConfigId(g.config_id);
        entity.setGroupId(groupId);
        entity.getRotation().set(g.rot);
        entity.setState(state);

        entity.setPointType(g.point_type);
        entity.setRouteConfig(BaseRoute.fromSceneGadget(g));
        entity.setMetaGadget(g);
        entity.buildContent();

        return entity;
    }

    public EntityNPC createNPC(SceneNPC npc, int blockId, int suiteId) {
        return new EntityNPC(getScene(), npc, blockId, suiteId);
    }

    public EntityMonster createMonster(int groupId, int blockId, SceneMonster monster) {
        if (monster == null) {
            return null;
        }

        var data = GameData.getMonsterDataMap().get(monster.monster_id);

        if (data == null) {
            return null;
        }

        // Calculate level
        int level = getScene().getLevelForMonster(monster.config_id, monster.level);

        // Spawn mob
        EntityMonster entity = new EntityMonster(getScene(), data, monster.pos, monster.rot, level);
        entity.setGroupId(groupId);
        entity.setBlockId(blockId);
        entity.setConfigId(monster.config_id);
        entity.setPoseId(monster.pose_id);
        entity.setMetaMonster(monster);

        this.getScriptMonsterSpawnService()
                .onMonsterCreatedListener
                .forEach(action -> action.onNotify(entity));

        return entity;
    }
	
	public EntityMonster createMonsterByConfigIdByPos(SceneGroup group, int configId, Position pos, Position rot) {
		if (group == null) {
			Grasscutter.getLogger().warn("CreateMonsterByConfigIdByPos called with null group");
			return null;
		}

		if (group.monsters == null) {
			Grasscutter.getLogger()
					.warn("CreateMonsterByConfigIdByPos could not find monster table in group {}", group.id);
			return null;
		}

		SceneMonster monster = group.monsters.get(configId);
		if (monster == null) {
			Grasscutter.getLogger()
					.warn(
							"CreateMonsterByConfigIdByPos could not find monster config {} in group {}",
							configId,
							group.id);
			return null;
		}

		var data = GameData.getMonsterDataMap().get(monster.monster_id);
		if (data == null) {
			Grasscutter.getLogger()
					.warn(
							"CreateMonsterByConfigIdByPos could not find MonsterData for monsterId {} in group {}, config {}",
							monster.monster_id,
							group.id,
							configId);
			return null;
		}

		Position spawnPos = pos != null ? pos : monster.pos;
		Position spawnRot = rot != null ? rot : monster.rot;

		int level = getScene().getLevelForMonster(monster.config_id, monster.level);

		EntityMonster entity = new EntityMonster(getScene(), data, spawnPos, spawnRot, level);
		entity.setGroupId(group.id);
		entity.setBlockId(group.block_id);
		entity.setConfigId(monster.config_id);
		entity.setPoseId(monster.pose_id);
		entity.setMetaMonster(monster);

		this.getScriptMonsterSpawnService()
				.onMonsterCreatedListener
				.forEach(action -> action.onNotify(entity));

		return entity;
	}

    public void addEntity(GameEntity gameEntity) {
        getScene().addEntity(gameEntity);
    }

    public void meetEntities(List<? extends GameEntity> gameEntity) {
        getScene().addEntities(gameEntity, VisionTypeOuterClass.VisionType.VisionType_VISION_MEET);
    }

    public void addEntities(List<? extends GameEntity> gameEntity) {
        getScene().addEntities(gameEntity);
    }

    public void removeEntities(List<? extends GameEntity> gameEntity) {
        getScene()
                .removeEntities(
                        gameEntity.stream().map(e -> (GameEntity) e).collect(Collectors.toList()),
                        VisionTypeOuterClass.VisionType.VisionType_VISION_REFRESH);
    }

    public RTree<SceneBlock, Geometry> getBlocksIndex() {
        return meta.sceneBlockIndex;
    }

    public void removeMonstersInGroup(SceneGroup group) {
        var configSet =
                group.monsters.values().stream().map(m -> m.config_id).collect(Collectors.toSet());
        var toRemove =
                getScene().getEntities().values().stream()
                        .filter(e -> e instanceof EntityMonster)
                        .filter(e -> e.getGroupId() == group.id)
                        .filter(e -> configSet.contains(e.getConfigId()))
                        .toList();

        getScene().removeEntities(toRemove, VisionTypeOuterClass.VisionType.VisionType_VISION_MISS);
    }

    public void removeMonstersInGroup(SceneGroup group, SceneSuite suite) {
        var configSet = suite.sceneMonsters.stream().map(m -> m.config_id).collect(Collectors.toSet());
        var toRemove =
                getScene().getEntities().values().stream()
                        .filter(e -> e instanceof EntityMonster)
                        .filter(e -> e.getGroupId() == group.id)
                        .filter(e -> configSet.contains(e.getConfigId()))
                        .toList();

        getScene().removeEntities(toRemove, VisionTypeOuterClass.VisionType.VisionType_VISION_MISS);
    }

    public void removeGadgetsInGroup(SceneGroup group, SceneSuite suite) {
        var configSet = suite.sceneGadgets.stream().map(m -> m.config_id).collect(Collectors.toSet());
        var toRemove =
                getScene().getEntities().values().stream()
                        .filter(e -> e instanceof EntityGadget)
                        .filter(e -> e.getGroupId() == group.id)
                        .filter(e -> configSet.contains(e.getConfigId()))
                        .toList();

        getScene().removeEntities(toRemove, VisionTypeOuterClass.VisionType.VisionType_VISION_MISS);
    }

    public void killMonstersInGroup(SceneGroup group, SceneSuite suite) {
        var configSet = suite.sceneMonsters.stream().map(m -> m.config_id).collect(Collectors.toSet());
        var toRemove =
                getScene().getEntities().values().stream()
                        .filter(e -> e instanceof EntityMonster)
                        .filter(e -> e.getGroupId() == group.id)
                        .filter(e -> configSet.contains(e.getConfigId()))
                        .toList();

        toRemove.forEach(getScene()::killEntity);
    }

    public void killGadgetsInGroup(SceneGroup group, SceneSuite suite) {
        var configSet = suite.sceneGadgets.stream().map(m -> m.config_id).collect(Collectors.toSet());
        var toRemove =
                getScene().getEntities().values().stream()
                        .filter(e -> e instanceof EntityGadget)
                        .filter(e -> e.getGroupId() == group.id)
                        .filter(e -> configSet.contains(e.getConfigId()))
                        .toList();

        toRemove.forEach(getScene()::killEntity);
    }

    private static class GroupTimer {
        private int taskId;
    }

    public int startKillSealBattle(
            int groupId, int gadgetId, int monsterGroupId, int kills, int seconds) {
        var gadget = scene.getEntityByConfigId(gadgetId, groupId);
        if (!(gadget instanceof EntityGadget) || monsterGroupId <= 0 || kills <= 0 || seconds <= 0) {
            return 1;
        }

        var battle = new SealBattle(
                groupId, gadgetId, gadget.getId(), kills, System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds));
        if (sealBattles.putIfAbsent(monsterGroupId, battle) != null) {
            return 1;
        }
        callEvent(new ScriptArgs(groupId, EventType.EVENT_SEAL_BATTLE_BEGIN, gadgetId).setSourceEntityId(gadget.getId()));
        return 0;
    }

    public void onSealBattleMonsterDeath(EntityMonster monster) {
        sealBattles.computeIfPresent(monster.getGroupId(), (groupId, battle) -> {
            if (System.nanoTime() - battle.deadline() >= 0) {
                endSealBattle(battle, false);
                return null;
            }
            var progress = battle.countKill();
            if (progress.remainingKills() == 0) {
                endSealBattle(progress, true);
                return null;
            }
            return progress;
        });
    }

    public void tickSealBattles() {
        var now = System.nanoTime();
        sealBattles.forEach((groupId, battle) -> {
            if (now - battle.deadline() >= 0 && sealBattles.remove(groupId, battle)) {
                endSealBattle(battle, false);
            }
        });
    }

    private void endSealBattle(SealBattle battle, boolean success) {
        callEvent(new ScriptArgs(
                battle.groupId(), EventType.EVENT_SEAL_BATTLE_END, battle.gadgetId(), success ? 1 : 0)
                .setSourceEntityId(battle.entityId()));
    }

    public synchronized int createGroupTimerEvent(int groupID, String source, double time) {
        var group = getGroupById(groupID);
        if (group == null || group.triggers == null) return 1;
        boolean hasTrigger = group.triggers.values().stream()
                .anyMatch(trigger -> trigger.getEvent() == EVENT_TIMER_EVENT
                        && (trigger.getSource().isEmpty() || trigger.getSource().equals(source)));
        if (!hasTrigger) return 1;

        cancelGroupTimerEvent(groupID, source);
        var key = new Pair<>(groupID, source);
        var timer = new GroupTimer();
        activeGroupTimers.put(key, timer);
        timer.taskId = Grasscutter.getGameServer().getScheduler().scheduleDelayedTask(
                () -> {
                    synchronized (this) {
                        if (!activeGroupTimers.remove(key, timer)) return;
                    }
                    callEvent(new ScriptArgs(groupID, EVENT_TIMER_EVENT).setEventSource(source));
                },
                (int) time);
        return 0;
    }

    public synchronized int cancelGroupTimerEvent(int groupID, String source) {
        var timer = activeGroupTimers.remove(new Pair<>(groupID, source));
        if (timer != null) Grasscutter.getGameServer().getScheduler().cancelTask(timer.taskId);
        return 0;
    }

    // todo use killed monsters instead of spawned entites for check?
    public boolean isClearedGroupMonsters(int groupId) {
        val groupInstance = getGroupInstanceById(groupId);
        if (groupInstance == null || groupInstance.getLuaGroup() == null) return false;

        val monsters = groupInstance.getLuaGroup().monsters;

        if (monsters == null || monsters.isEmpty()) return true;

        return monsters.values().stream()
                .noneMatch(
                        m -> {
                            val entity = scene.getEntityByConfigId(m.config_id, groupId);
                            return entity != null && entity.getGroupId() == groupId;
                        });
    }

    /**
     * Registers a new time axis for this scene. Starts the time axis after.
     *
     * @param timeAxis The time axis.
     */
    public void initTimeAxis(SceneTimeAxis timeAxis) {
        this.timeAxis.put(timeAxis.getIdentifier(), timeAxis);
    }

    /**
     * Terminates a time axis.
     *
     * @param identifier The identifier of the time axis.
     */
    public void stopTimeAxis(String identifier) {
        var timeAxis = this.timeAxis.get(identifier);
        if (timeAxis != null) {
            timeAxis.stop();
        }
    }

    public synchronized void onDestroy() {
        var scheduler = Grasscutter.getGameServer().getScheduler();
        activeGroupTimers.values().forEach(timer -> scheduler.cancelTask(timer.taskId));
        activeGroupTimers.clear();
    }
}
