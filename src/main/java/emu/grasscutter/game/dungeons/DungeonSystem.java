package emu.grasscutter.game.dungeons;

import emu.grasscutter.*;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.ScenePointEntry;
import emu.grasscutter.data.excels.dungeon.*;
import emu.grasscutter.game.dungeons.handlers.DungeonBaseHandler;
import emu.grasscutter.game.dungeons.fallback.MissingDomainFallbackManager;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.*;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.Uint32PairOuterClass.Uint32Pair;
import emu.grasscutter.server.game.*;
import emu.grasscutter.server.packet.send.PacketDungeonEntryInfoRsp;
import it.unimi.dsi.fastutil.ints.*;
import java.util.List;
import java.util.Objects;

public final class DungeonSystem extends BaseGameSystem {
    private static final BasicDungeonSettleListener basicDungeonSettleObserver =
            new BasicDungeonSettleListener();
    private final Int2ObjectMap<DungeonBaseHandler> passCondHandlers;

    public DungeonSystem(GameServer server) {
        super(server);

        this.passCondHandlers = new Int2ObjectOpenHashMap<>();
        this.registerHandlers();
    }

    public void registerHandlers() {
        this.registerHandlers(this.passCondHandlers, DungeonBaseHandler.class);
    }

    public <T> void registerHandlers(Int2ObjectMap<T> map, Class<T> clazz) {
        var handlerClasses = Grasscutter.reflector.getSubTypesOf(clazz);
        for (var obj : handlerClasses) {
            this.registerHandler(map, obj);
        }
    }

    public <T> void registerHandler(Int2ObjectMap<T> map, Class<? extends T> handlerClass) {
        try {
            DungeonValue opcode = handlerClass.getAnnotation(DungeonValue.class);

            if (opcode == null || opcode.value() == null) {
                return;
            }

            map.put(opcode.value().ordinal(), handlerClass.getDeclaredConstructor().newInstance());
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * Sends the entry info for the given dungeon point to the player.
     *
     * @param player The player to send the entry info to.
     * @param pointId The dungeon point ID.
     */
    public void sendEntryInfoFor(Player player, int pointId, int sceneId) {
        var entry = GameData.getScenePointEntryById(sceneId, pointId);
        if (entry == null) {
            // An invalid point ID was sent.
            player.sendPacket(new PacketDungeonEntryInfoRsp());
            return;
        }

        // Check if the player has quests with dungeon IDs.
        var questDungeons = player.getQuestManager().questsForDungeon(entry);

        if (questDungeons.size() > 0) {
            player.sendPacket(new PacketDungeonEntryInfoRsp(player, entry.getPointData(), questDungeons));
        } else {
            player.sendPacket(new PacketDungeonEntryInfoRsp(player, entry.getPointData()));
        }
    }

    /** Sends the entry info for a batch of scene/point pairs. */
    public void sendEntryInfoFor(Player player, List<Uint32Pair> points) {
        var entries = points.stream()
                .map(point -> GameData.getScenePointEntryById(point.getKey(), point.getValue()))
                .filter(Objects::nonNull)
                .filter(entry -> entry.getPointData() != null)
                .distinct()
                .toList();
        player.sendPacket(new PacketDungeonEntryInfoRsp(player, entries));
    }

    public boolean triggerCondition(
            DungeonPassConfigData.DungeonPassCondition condition, int... params) {
        var handler = passCondHandlers.get(condition.getCondType().ordinal());

        if (handler == null) {
            Grasscutter.getLogger()
                    .debug("Could not trigger condition {} at {}", condition.getCondType(), params);
            return false;
        }

        return handler.execute(condition, params);
    }

    /**
     * Whether a weekday-rotation domain (talent books, weapon materials) is closed today. A domain
     * that appears in no weekday rotation is never closed. With the allDailyDomainsOpen option every
     * rotation domain counts as open.
     */
    public static boolean isClosedToday(int dungeonId) {
        if (emu.grasscutter.config.Configuration.GAME_OPTIONS.allDailyDomainsOpen) return false;
        int day = Grasscutter.getCurrentDayOfWeek();
        boolean inRotation = false;
        for (var rotation : GameData.getDailyDungeonDataMap().values()) {
            boolean listed = false;
            for (int d = java.util.Calendar.SUNDAY; d <= java.util.Calendar.SATURDAY; d++) {
                int[] ids = rotation.getDungeonsByDay(d);
                if (ids == null) continue;
                for (int id : ids) {
                    if (id != dungeonId) continue;
                    listed = true;
                    if (d == day) return false;
                }
            }
            inRotation |= listed;
        }
        return inRotation;
    }

    public boolean enterDungeon(Player player, int pointId, int dungeonId, boolean savePrevious) {
        return enterDungeon(player, pointId, dungeonId, savePrevious, basicDungeonSettleObserver);
    }

    public boolean enterDungeon(Player player, int pointId, int dungeonId, boolean savePrevious,
            DungeonSettleListener settleListener) {
        DungeonData data = GameData.getDungeonDataMap().get(dungeonId);

        if (data == null) {
            return false;
        }
        Grasscutter.getLogger()
                .debug(
                        "{} ({}) is trying to enter dungeon {}.",
                        player.getNickname(),
                        player.getUid(),
                        dungeonId);

        int previousScene = player.getScene().getId();
        if (!player.getWorld().transferPlayerToScene(player, data.getSceneId(), data)) {
            return false;
        }

        var scene = player.getScene();
        scene.setDungeonManager(new DungeonManager(scene, data));
        MissingDomainFallbackManager.install(scene, data);
        scene.addDungeonSettleObserver(settleListener);
        if (savePrevious) {
            scene.setPrevScene(previousScene);
            scene.setPrevScenePoint(pointId);
        }
        return true;
    }

    /** used in tower dungeons handoff */
    public boolean handoffDungeon(
            Player player, int dungeonId, List<DungeonSettleListener> dungeonSettleListeners) {
        DungeonData data = GameData.getDungeonDataMap().get(dungeonId);

        if (data == null) {
            return false;
        }
        Grasscutter.getLogger()
                .info(
                        "{}({}) is trying to enter tower dungeon {}",
                        player.getNickname(),
                        player.getUid(),
                        dungeonId);

        if (player.getWorld().transferPlayerToScene(player, data.getSceneId(), data)) {
            var scene = player.getScene();
            var dungeonManager = new DungeonManager(scene, data);
            dungeonManager.setTowerDungeon(true);
            scene.setDungeonManager(dungeonManager);
            dungeonSettleListeners.forEach(scene::addDungeonSettleObserver);
        }
        return true;
    }

    // Adapted from AstaPS (MeChen618/AstaPS, GPL-3.0), commit 0dd205b8
    /** Makes leaving {@code dungeonId} put the player at a DungeonExit point of the quest's choice. */
    public static boolean setQuestDungeonExit(Player player, int dungeonId, int sceneId, int pointId) {
        if (dungeonId <= 0
                || !GameData.getDungeonDataMap().containsKey(dungeonId)
                || resolveQuestDungeonExit(sceneId, pointId) == null) {
            return false;
        }
        if (player.getPlayerProgress().setQuestDungeonExit(dungeonId, sceneId, pointId)) {
            player.save();
        }
        return true;
    }

    private static ScenePointEntry resolveQuestDungeonExit(int sceneId, int pointId) {
        // Scene point keys use 16 bits for the point ID.
        if (sceneId <= 0 || pointId <= 0 || pointId > 0xffff) return null;
        var scene = GameData.getSceneDataMap().get(sceneId);
        if (scene == null || scene.getSceneType() != SceneType.SCENE_WORLD) return null;

        var entry = GameData.getScenePointEntryById(sceneId, pointId);
        if (entry == null || entry.getSceneId() != sceneId) return null;
        var point = entry.getPointData();
        if (!"DungeonExit".equals(point.getType())) return null;

        var position = point.getTranPos();
        if (position == null
                || !Float.isFinite(position.getX())
                || !Float.isFinite(position.getY())
                || !Float.isFinite(position.getZ())) {
            return null;
        }
        return entry;
    }

    public void exitDungeon(Player player) {
        Scene scene = player.getScene();

        if (scene == null || scene.getSceneType() != SceneType.SCENE_DUNGEON) {
            return;
        }

        // Get previous scene
        int prevScene = scene.getPrevScene() > 0 ? scene.getPrevScene() : 3;

        // Get previous position
        var dungeonManager = scene.getDungeonManager();
        DungeonData dungeonData = dungeonManager != null ? dungeonManager.getDungeonData() : null;
        Position prevPos = new Position(GameConstants.START_POSITION);

        if (dungeonData != null) {
            // A quest may have chosen where this dungeon lets the player out (host's world only).
            var target =
                    scene.getHost() == player
                            ? player.getPlayerProgress().getQuestDungeonExit(dungeonData.getId())
                            : null;
            ScenePointEntry entry =
                    target == null
                            ? null
                            : resolveQuestDungeonExit(target.getSceneId(), target.getPointId());
            if (entry != null) {
                prevScene = entry.getSceneId();
            } else {
                entry = GameData.getScenePointEntryById(prevScene, scene.getPrevScenePoint());
            }

            if (entry != null && entry.getPointData().getTranPos() != null) {
                prevPos.set(entry.getPointData().getTranPos());
            }
            if (!dungeonManager.isFinishedSuccessfully()) {
                dungeonManager.quitDungeon();
            }

            dungeonManager.unsetTrialTeam(player);
        }
        player.getTowerManager().clearEntry();

        // clean temp team if it has
        if (!player.getTeamManager().cleanTemporaryTeam()) {
            // no temp team. Will use real current team, but check
            // for any dead avatar to prevent switching into them.
            player.getTeamManager().checkCurrentAvatarIsAlive(null);
        }
        if (dungeonManager != null) dungeonManager.setTowerDungeon(false);

        // Transfer player back to world after a small delay.
        // This wait is important for avoiding double teleports,
        // which specifically happen when player quits a dungeon
        // by teleporting to map waypoints.
        // From testing, 200ms seem reasonable.
        player.getWorld().queueTransferPlayerToScene(player, prevScene, prevPos, 200);
    }

    /** Restarts the player's domain run. Returns true once the player is in a fresh run. */
    public boolean restartDungeon(Player player) {
        var scene = player == null ? null : player.getScene();
        if (scene == null) {
            return false;
        }
        var dungeonManager = scene.getDungeonManager();
        if (dungeonManager == null || dungeonManager.getDungeonData() == null) {
            return false;
        }
        // One restart at a time per run (a repeated request must not tear down the new run).
        synchronized (dungeonManager) {
            if (player.getScene() != scene || scene.getDungeonManager() != dungeonManager) {
                return false;
            }
            return this.restartDungeon(player, scene, dungeonManager);
        }
    }

    private boolean restartDungeon(Player player, Scene scene, DungeonManager dungeonManager) {
        var dungeonData = dungeonManager.getDungeonData();
        var sceneId = dungeonData.getSceneId();
        var isTower = dungeonManager.isTowerDungeon();

        if (isTower) {
            player.getTowerManager().removeBenedictionEffects();
            player.getTeamManager().useTemporaryTeam(0);
        }

        // Forward over previous scene and scene point
        var prevScene = scene.getPrevScene();
        var pointId = scene.getPrevScenePoint();

        var team = player.getTeamManager();
        if (team.getActiveTeam().stream().noneMatch(avatar -> avatar.isAlive())) {
            team.getActiveTeam().forEach(avatar -> team.reviveAvatar(avatar.getAvatar()));
        }

        // Force teardown so the scene is rebuilt fresh instead of reused stale.
        scene.setDontDestroyWhenEmpty(false);
        // Snapshot first: removing a player changes the scene's player list.
        List.copyOf(scene.getPlayers()).forEach(scene::removePlayer);

        if (player.getWorld().transferPlayerToScene(player, sceneId, dungeonData)) {
            scene = player.getScene();
            scene.setPrevScene(prevScene);
            scene.setPrevScenePoint(pointId);
            var newManager = new DungeonManager(scene, dungeonData);
            newManager.setTowerDungeon(isTower);
            scene.setDungeonManager(newManager);
            if (isTower) {
                scene.addDungeonSettleObserver(new TowerDungeonSettleListener());
            } else {
				MissingDomainFallbackManager.install(scene, dungeonData);
                scene.addDungeonSettleObserver(basicDungeonSettleObserver);
            }
            return true;
        }
        return false;
    }
}
