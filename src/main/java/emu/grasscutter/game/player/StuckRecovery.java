package emu.grasscutter.game.player;

import static emu.grasscutter.utils.lang.Language.translate;

import dev.morphia.annotations.Entity;
import dev.morphia.annotations.Transient;
import emu.grasscutter.GameConstants;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.game.home.HomeWorld;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.scripts.ScriptLoader;
import emu.grasscutter.utils.Utils;
import java.util.Comparator;
import java.util.Objects;

/**
 * Gets a player out of a spot where their game never finishes loading. Every login sends them back
 * to the saved position, so without this such an account stays unusable.
 *
 * <p>A login counts as failed when the player disconnects before the client reports the scene as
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

    /** Move on the next login (the unstuck command). */
    private boolean requested;

    private int waypointSceneId;
    private int waypointId;

    /** The login's scene entry was sent and the client has not finished it. */
    @Transient private boolean loading;

    @Transient private Position movedTo;
    @Transient private String notice;

    private record Spot(int sceneId, Position pos) {}

    /** Remembers the Teleport Waypoint or Statue the player last travelled to in their own world. */
    public void onWaypointUsed(Player player, int sceneId, int pointId) {
        if (player.getWorld() == null || player.getWorld().getHost() != player) return;
        if (!TeamManager.isRevivePoint(GameData.getScenePointEntryById(sceneId, pointId))) return;

        this.waypointSceneId = sceneId;
        this.waypointId = pointId;
    }

    /** Login, before the player is put into a scene: moves them if they are stuck. */
    void beforeEnterWorld(Player player) {
        this.movedTo = null;
        this.notice = null;

        int sceneId = player.getSceneId();
        boolean stuck =
                this.failedLoads >= FAILED_LOADS_BEFORE_MOVE
                        && !isType(sceneId, SceneType.SCENE_DUNGEON)
                        && this.isFailedSpot(sceneId, player.getPosition());
        if (!stuck && !this.requested) return;

        var spot = this.pickSpot(player, sceneId, player.getPosition(), stuck && this.movedAfterFailure);
        Grasscutter.getLogger()
                .info(
                        "Moving uid {} from scene {} {} to scene {} {} ({})",
                        player.getUid(),
                        sceneId,
                        player.getPosition(),
                        spot.sceneId(),
                        spot.pos(),
                        stuck ? "the last logins did not finish loading" : "unstuck requested");

        player.setSceneId(spot.sceneId());
        player.getPosition().set(spot.pos());
        player.updateLastSafePosition(spot.pos());

        this.movedTo = spot.pos();
        this.notice = stuck ? "commands.unstuck.moved_after_failed_loads" : "commands.unstuck.moved";
        this.movedAfterFailure |= stuck;
        this.failedLoads = 0;
        this.requested = false;
    }

    /** Login, right before the scene entry is sent. */
    void beforeSceneEntry(Player player) {
        // A quest that restarts its step on login must not put the player back.
        if (this.movedTo != null) {
            player.getPosition().set(this.movedTo);
            this.movedTo = null;
        }
        this.loading = true;
    }

    /** The client finished entering a scene. */
    public void onSceneEntered(Player player) {
        if (!this.loading) return;
        this.loading = false;

        if (this.notice != null) {
            player.dropMessage(translate(player, this.notice));
            this.notice = null;
        }
        if (this.failedLoads != 0 || this.movedAfterFailure) {
            this.failedLoads = 0;
            this.movedAfterFailure = false;
            player.save();
        }
    }

    /** Logout, before anything moves the player. The logout save stores the result. */
    void onDisconnect(Player player) {
        if (!this.loading) return;
        this.loading = false;

        if (isType(player.getSceneId(), SceneType.SCENE_DUNGEON)) return;

        this.failedLoads =
                this.isFailedSpot(player.getSceneId(), player.getPosition()) ? this.failedLoads + 1 : 1;
        this.failedSceneId = player.getSceneId();
        this.failedPos = player.getPosition().clone();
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
            this.requested = true;
            player.save();
            return "commands.unstuck.next_login";
        }

        // A client sitting on a loading screen would ignore a teleport: disconnect it instead.
        if (world == null || this.loading || player.getSceneLoadState() != Player.SceneLoadState.LOADED) {
            this.requested = true;
            player.getSession().close();
            return "commands.unstuck.next_login";
        }

        if (isType(player.getSceneId(), SceneType.SCENE_DUNGEON)) {
            player.getServer().getDungeonSystem().exitDungeon(player);
            return "commands.unstuck.left_dungeon";
        }

        var spot = this.pickSpot(player, player.getSceneId(), player.getPosition(), false);
        boolean moved =
                world instanceof HomeWorld
                        ? player
                                .getServer()
                                .getHomeWorldMPSystem()
                                .leaveCoop(player, spot.sceneId(), spot.pos())
                        : world.transferPlayerToScene(player, spot.sceneId(), spot.pos().clone());
        if (!moved) return "commands.unstuck.failed";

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

        return new Spot(3, GameConstants.START_POSITION.clone());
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
