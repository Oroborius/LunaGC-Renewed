package emu.grasscutter.game.player;

import static emu.grasscutter.utils.lang.Language.translate;

import dev.morphia.annotations.Entity;
import dev.morphia.annotations.Transient;
import emu.grasscutter.GameConstants;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.home.HomeWorld;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.quest.GameMainQuest;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.scripts.ScriptLoader;
import emu.grasscutter.utils.Utils;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Gets a player out of a spot where their game never finishes loading. Every login sends them back
 * to the saved position, so without this such an account stays unusable.
 *
 * <p>A login counts as failed when the connection drops before the client reports the scene as
 * entered. After two failures in a row at the same spot, the next login starts somewhere else.
 */
@Entity(useDiscriminator = false)
public class StuckRecovery {
    private static final int FAILED_LOADS_BEFORE_MOVE = 2;
    /** Failed logins this close together are the same spot. */
    private static final double SAME_SPOT = 30;
    /** A safe spot has to be this far from the stuck one, or it may load the same surroundings. */
    private static final double KEEP_AWAY = 200;

    private int failedLoads;
    private int failedSceneId;
    private Position failedPos;
    /** Moved after failed loads and not loaded since: the next move goes to Mondstadt's start. */
    private boolean movedAfterFailure;

    private boolean automaticRecoveryExhausted;

    private int recoveredFromSceneId;
    private Position recoveredFrom;
    /** Hash of each active main quest's child states when the player was moved. */
    private Map<Integer, Integer> recoveredQuestStates;

    private int waypointSceneId;
    private int waypointId;

    @Transient private LoginAttempt loginAttempt;
    @Transient private Position movedTo;
    @Transient private String notice;
    @Transient private boolean skippedQuestRewind;

    private record Spot(int sceneId, Position pos) {}

    /** The login's scene entry. "recovering" if it was moved or kept away from the old spot. */
    private record LoginAttempt(int token, Spot spot, boolean recovering) {}

    /** Remembers the Teleport Waypoint or Statue the player last travelled to in their own world. */
    public void onWaypointUsed(Player player, int sceneId, int pointId) {
        if (player.getWorld() == null || player.getWorld().getHost() != player) return;
        if (!TeamManager.isRevivePoint(GameData.getScenePointEntryById(sceneId, pointId))) return;

        this.waypointSceneId = sceneId;
        this.waypointId = pointId;
    }

    /** Login, before the player is put into a scene: moves them if they are stuck. */
    void beforeEnterWorld(Player player) {
        boolean requested = DatabaseHelper.consumeUnstuckRequest(player.getUid());
        int sceneId = player.getSceneId();
        var position = player.getPosition();
        boolean stuck =
                !this.automaticRecoveryExhausted
                        && this.failedLoads >= FAILED_LOADS_BEFORE_MOVE
                        && !isType(sceneId, SceneType.SCENE_DUNGEON)
                        && this.isFailedSpot(sceneId, position);
        if (!stuck && !requested) return;

        var spot = this.pickSpot(player, sceneId, position, !requested && this.movedAfterFailure);
        if (spot == null) {
            Grasscutter.getLogger()
                    .info("No suitable recovery destination for uid {} at scene {} {}",
                            player.getUid(), sceneId, position);
            if (stuck) {
                this.automaticRecoveryExhausted = true;
                player.save();
            }
            if (requested) this.notice = "commands.unstuck.no_destination";
            return;
        }

        Grasscutter.getLogger()
                .info(
                        "Moving uid {} from scene {} {} to scene {} {} ({})",
                        player.getUid(),
                        sceneId,
                        position,
                        spot.sceneId(),
                        spot.pos(),
                        requested ? "unstuck requested" : "the last logins did not finish loading");

        this.rememberRecoveredSpot(sceneId, position);
        player.setSceneId(spot.sceneId());
        position.set(spot.pos());
        player.updateLastSafePosition(spot.pos());

        this.movedTo = spot.pos();
        this.notice = requested ? "commands.unstuck.moved" : "commands.unstuck.moved_after_failed_loads";
        this.movedAfterFailure = !requested;
        this.automaticRecoveryExhausted = false;
        this.failedLoads = 0;
    }

    /** Records the quest states of a fresh recovery, before login can rewind any quests. */
    public void beforeQuestRewinds(Player player) {
        if (this.recoveredFrom == null || this.recoveredQuestStates != null) return;

        this.recoveredQuestStates = new HashMap<>();
        for (var quest : player.getQuestManager().getActiveMainQuests()) {
            this.recoveredQuestStates.put(quest.getParentQuestId(), questStates(quest));
        }
    }

    /**
     * Whether a login rewind would undo a recovery: it leads back to the old spot, and the quest has
     * not changed since the player was moved away.
     */
    public boolean skipQuestRewind(int sceneId, GameMainQuest quest, Position destination) {
        if (!this.isRecoveredSpot(sceneId, destination)
                || this.recoveredQuestStates == null
                || !Objects.equals(
                        this.recoveredQuestStates.get(quest.getParentQuestId()), questStates(quest)))
            return false;

        this.skippedQuestRewind = true;
        return true;
    }

    private static int questStates(GameMainQuest quest) {
        return quest.getChildQuests().values().stream()
                .map(child -> child.getSubQuestId() + ":" + child.getState().getValue())
                .sorted()
                .collect(Collectors.joining(","))
                .hashCode();
    }

    private void rememberRecoveredSpot(int sceneId, Position position) {
        this.recoveredFromSceneId = sceneId;
        this.recoveredFrom = position.clone();
        this.recoveredQuestStates = null;
    }

    private boolean isRecoveredSpot(int sceneId, Position position) {
        return this.recoveredFrom != null
                && this.recoveredFromSceneId == sceneId
                && Utils.getDist(this.recoveredFrom, position) < SAME_SPOT;
    }

    /** Applies the recovery position after login setup and before building the scene notification. */
    void applyRecoveryPosition(Player player) {
        if (this.movedTo != null) player.getPosition().set(this.movedTo);
    }

    /** The login's scene entry has been built: remember what it loads. */
    void onLoginSceneEntry(Player player) {
        this.loginAttempt =
                new LoginAttempt(
                        player.getEnterSceneToken(),
                        new Spot(player.getSceneId(), player.getPosition().clone()),
                        this.movedTo != null || this.skippedQuestRewind);
        this.movedTo = null;
        this.skippedQuestRewind = false;
    }

    /** The login's entry, unless it finished or another scene entry has replaced it. */
    private LoginAttempt pendingLogin(Player player) {
        var attempt = this.loginAttempt;
        return attempt != null && attempt.token() == player.getEnterSceneToken() ? attempt : null;
    }

    /** The client finished entering a scene. */
    public void onSceneEntered(Player player) {
        var attempt = this.pendingLogin(player);
        if (attempt == null) return;
        this.loginAttempt = null;

        boolean save = false;
        if (this.notice != null) {
            player.dropMessage(translate(player, this.notice));
            this.notice = null;
            save = true;
        }
        if (this.failedLoads != 0 || this.movedAfterFailure || this.automaticRecoveryExhausted) {
            this.failedLoads = 0;
            this.movedAfterFailure = false;
            this.automaticRecoveryExhausted = false;
            save = true;
        }
        // An ordinary login that loaded somewhere else: the old spot needs no more protection.
        if (this.recoveredFrom != null
                && !attempt.recovering()
                && !this.isRecoveredSpot(attempt.spot().sceneId(), attempt.spot().pos())) {
            this.recoveredFrom = null;
            this.recoveredQuestStates = null;
            save = true;
        }
        if (save) player.save();
    }

    /** Records the login spot when the connection drops before it finished loading. */
    void onDisconnect(Player player) {
        var attempt = this.pendingLogin(player);
        this.loginAttempt = null;
        if (attempt == null) return;

        var spot = attempt.spot();
        if (isType(spot.sceneId(), SceneType.SCENE_DUNGEON)) return;

        if (this.isFailedSpot(spot.sceneId(), spot.pos())) {
            if (!this.automaticRecoveryExhausted) this.failedLoads++;
        } else {
            this.automaticRecoveryExhausted = false;
            this.failedLoads = 1;
            this.failedSceneId = spot.sceneId();
            this.failedPos = spot.pos();
        }
    }

    /**
     * Moves an online player now, or on their next login if their game is not in a state to be moved.
     *
     * @return The language key describing what happened.
     */
    public String unstuck(Player player) {
        var world = player.getWorld();
        if (world != null && world.getHost() != player) return "commands.unstuck.guest";

        if (!player.isOnline()) {
            return DatabaseHelper.requestUnstuck(player.getUid())
                    ? "commands.unstuck.next_login" : "commands.unstuck.failed";
        }

        // Queue recovery for a player that is still entering a scene.
        if (world == null || this.pendingLogin(player) != null
                || player.getSceneLoadState() != Player.SceneLoadState.LOADED) {
            if (!DatabaseHelper.requestUnstuck(player.getUid())) return "commands.unstuck.failed";
            player.getSession().close();
            return "commands.unstuck.next_login";
        }

        var scene = player.getScene();
        if (scene != null
                && scene.getSceneType() == SceneType.SCENE_DUNGEON
                && scene.getDungeonManager() != null) {
            player.getServer().getDungeonSystem().exitDungeon(player);
            return "commands.unstuck.left_dungeon";
        }

        int sceneId = player.getSceneId();
        var previousPosition = player.getPosition().clone();
        var spot = this.pickSpot(player, sceneId, previousPosition, false);
        if (spot == null) return "commands.unstuck.no_destination";

        boolean moved =
                world instanceof HomeWorld
                        ? player
                                .getServer()
                                .getHomeWorldMPSystem()
                                .leaveCoop(player, spot.sceneId(), spot.pos())
                        : world.transferPlayerToScene(player, spot.sceneId(), spot.pos().clone());
        if (!moved) return "commands.unstuck.failed";

        this.rememberRecoveredSpot(sceneId, previousPosition);
        this.beforeQuestRewinds(player);
        player.updateLastSafePosition(spot.pos());
        player.save();
        player.dropMessage(translate(player, "commands.unstuck.moved"));
        return "commands.unstuck.success";
    }

    /**
     * The last used waypoint, else the nearest unlocked one in this scene, else the scene's start,
     * else the start of Mondstadt.
     */
    private Spot pickSpot(Player player, int sceneId, Position stuckAt, boolean mondstadtOnly) {
        if (!mondstadtOnly) {
            var last =
                    usableWaypoint(player, this.waypointSceneId, this.waypointId, sceneId, stuckAt);
            if (last != null) return last;

            var nearest =
                    player.getUnlockedScenePoints(sceneId).stream()
                            .map(pointId -> usableWaypoint(player, sceneId, pointId, sceneId, stuckAt))
                            .filter(Objects::nonNull)
                            .min(Comparator.comparingDouble(spot -> Utils.getDist(spot.pos(), stuckAt)));
            if (nearest.isPresent()) return nearest.get();

            if (isType(sceneId, SceneType.SCENE_WORLD)) {
                var meta = ScriptLoader.getSceneMeta(sceneId);
                var born = meta == null || meta.config == null ? null : meta.config.born_pos;
                if (born != null && Utils.getDist(born, stuckAt) >= KEEP_AWAY) {
                    return new Spot(sceneId, born.clone());
                }
            }
        }

        return sceneId != 3 || Utils.getDist(GameConstants.START_POSITION, stuckAt) >= KEEP_AWAY
                ? new Spot(3, GameConstants.START_POSITION.clone())
                : null;
    }

    private static Spot usableWaypoint(
            Player player, int sceneId, int pointId, int stuckSceneId, Position stuckAt) {
        if (!isType(sceneId, SceneType.SCENE_WORLD)) return null;

        var point = GameData.getScenePointEntryById(sceneId, pointId);
        if (!TeamManager.isRevivePoint(point)
                || !player.getUnlockedScenePoints(sceneId).contains(pointId)
                || player.isScenePointForceLocked(sceneId, pointId)
                || player.isScenePointHidden(sceneId, pointId)) return null;

        var pos = point.getPointData().getTranPos();
        if (sceneId == stuckSceneId && Utils.getDist(pos, stuckAt) < KEEP_AWAY) return null;

        return new Spot(sceneId, pos.clone());
    }

    private boolean isFailedSpot(int sceneId, Position pos) {
        return this.failedPos != null
                && this.failedSceneId == sceneId
                && Utils.getDist(this.failedPos, pos) < SAME_SPOT;
    }

    private static boolean isType(int sceneId, SceneType type) {
        var data = GameData.getSceneDataMap().get(sceneId);
        return data != null && data.getSceneType() == type;
    }
}
