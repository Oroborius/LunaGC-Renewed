package emu.grasscutter.game.systems;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.CoopRequest;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.player.Player.SceneLoadState;
import emu.grasscutter.game.props.EnterReason;
import emu.grasscutter.game.world.World;
import emu.grasscutter.net.proto.EnterTypeOuterClass.EnterType;
import emu.grasscutter.net.proto.PlayerApplyEnterMpResultNotifyOuterClass;
import emu.grasscutter.net.proto.ReasonOuterClass;
import emu.grasscutter.server.game.*;
import emu.grasscutter.server.packet.send.*;
import java.util.List;

public class MultiplayerSystem extends BaseGameSystem {

    public MultiplayerSystem(GameServer server) {
        super(server);
    }

    public void applyEnterMp(Player player, int targetUid) {
        Player target = getServer().getPlayerByUid(targetUid);
        if (target == null) {
            Grasscutter.getLogger()
                    .info("[Coop] applyEnterMp: uid {} -> host {} is OFFLINE, rejecting", player.getUid(), targetUid);
            player.sendPacket(new PacketPlayerApplyEnterMpResultNotify(targetUid, "", false, ReasonOuterClass.Reason.Reason_PLAYER_CANNOT_ENTER_MP));
            return;
        }

        if (player.getWorld().isMultiplayer()) {
            Grasscutter.getLogger()
                    .info("[Coop] applyEnterMp: uid {} is already in an MP world, ignoring request to host {}", player.getUid(), targetUid);
            return;
        }

        // NOTE: do NOT early-return when a live request already exists. A joiner whose first
        // request popup was missed/dismissed by the host will re-request; if we swallowed it
        // silently the host would never see a new popup and the joiner would be stuck. Always
        // refresh the request and re-notify the host.
        CoopRequest existing = target.getCoopRequests().get(player.getUid());
        if (existing != null && !existing.isExpired()) {
            Grasscutter.getLogger()
                    .info("[Coop] applyEnterMp: uid {} re-requesting host {} (previous request still live, age {} ms); refreshing and re-notifying host", player.getUid(), targetUid, existing.getAgeMs());
        }

        CoopRequest request = new CoopRequest(player);
        target.getCoopRequests().put(player.getUid(), request);

        Grasscutter.getLogger()
                .info("[Coop] applyEnterMp: uid {} requested to join host {}; notifying host", player.getUid(), targetUid);
        target.sendPacket(new PacketPlayerApplyEnterMpNotify(player));
    }

    public void applyEnterMpReply(Player hostPlayer, int applyUid, boolean isAgreed) {

        CoopRequest request = hostPlayer.getCoopRequests().get(applyUid);
        if (request == null) {
            Grasscutter.getLogger()
                    .info("[Coop] applyEnterMpReply: host {} answered applyUid {} (agreed={}) but NO pending request exists", hostPlayer.getUid(), applyUid, isAgreed);
            return;
        }
        if (request.isExpired()) {
            // The request window elapsed before the host confirmed. Rather than silently
            // dropping it (which leaves the joiner stuck at 1/4 with no feedback), tell the
            // joiner it failed so its UI resets.
            Grasscutter.getLogger()
                    .warn("[Coop] applyEnterMpReply: host {} answered applyUid {} (agreed={}) but request EXPIRED after {} ms; declining so joiner is not left hanging", hostPlayer.getUid(), applyUid, isAgreed, request.getAgeMs());
            hostPlayer.getCoopRequests().remove(applyUid);
            request.getRequester().sendPacket(new PacketPlayerApplyEnterMpResultNotify(hostPlayer, false, ReasonOuterClass.Reason.Reason_PLAYER_CANNOT_ENTER_MP));
            return;
        }

        Player requester = request.getRequester();
        hostPlayer.getCoopRequests().remove(applyUid);

        Grasscutter.getLogger()
                .info("[Coop] applyEnterMpReply: host {} {} joiner {} (request age {} ms)", hostPlayer.getUid(), isAgreed ? "APPROVED" : "DECLINED", requester.getUid(), request.getAgeMs());

        if (requester.getWorld().isMultiplayer()) {
            Grasscutter.getLogger()
                    .info("[Coop] applyEnterMpReply: joiner {} is already in an MP world, cannot enter host {}", requester.getUid(), hostPlayer.getUid());
            request.getRequester().sendPacket(new PacketPlayerApplyEnterMpResultNotify(hostPlayer, false, ReasonOuterClass.Reason.Reason_PLAYER_CANNOT_ENTER_MP));
            return;
        }

        request.getRequester().sendPacket(new PacketPlayerApplyEnterMpResultNotify(hostPlayer, isAgreed, ReasonOuterClass.Reason.Reason_PLAYER_JUDGE));

        if (!isAgreed) {
            return;
        }

        if (!hostPlayer.getWorld().isMultiplayer()) {

            World world = new World(hostPlayer, true);

            world.addPlayer(hostPlayer);

            hostPlayer.sendPacket(new PacketPlayerEnterSceneNotify(hostPlayer, hostPlayer, EnterType.EnterType_ENTER_OTHER, EnterReason.HostFromSingleToMp, hostPlayer.getScene().getId(), hostPlayer.getPosition()));
            hostPlayer.sendPacket(new PacketEnterScenePeerNotify(hostPlayer));
        }

        requester.getPosition().set(hostPlayer.getPosition());
        requester.getRotation().set(hostPlayer.getRotation());
        requester.setSceneId(hostPlayer.getSceneId());

        var joinedWorld = hostPlayer.getWorld();
        joinedWorld.addPlayer(requester);
        for (Player peer : List.copyOf(joinedWorld.getPlayers())) {
            if (peer != requester) {
                peer.rememberCoopPlayer(requester.getUid());
                requester.rememberCoopPlayer(peer.getUid());
            }
        }

        Grasscutter.getLogger()
                .info("[Coop] applyEnterMpReply: joiner {} entered host {} world, scene {} now has {} player(s)", requester.getUid(), hostPlayer.getUid(), hostPlayer.getScene().getId(), hostPlayer.getWorld().getPlayers().size());

        requester.sendPacket(new PacketPlayerEnterSceneNotify(requester, hostPlayer, EnterType.EnterType_ENTER_OTHER, EnterReason.TeamJoin, hostPlayer.getScene().getId(), hostPlayer.getPosition()));
        requester.sendPacket(new PacketEnterScenePeerNotify(requester));
    }

    public boolean leaveCoop(Player player) {

        if (player.getCurHomeWorld().isInHome(player)) {
            return false;
        }

        if (!player.getWorld().isMultiplayer()) {
            return false;
        }

        for (Player p : player.getWorld().getPlayers()) {
            if (p.getSceneLoadState() != SceneLoadState.LOADED) {
                return false;
            }
        }

        World world = new World(player);
        world.addPlayer(player);

        player.sendPacket(new PacketPlayerEnterSceneNotify(player, EnterType.EnterType_ENTER_OTHER, EnterReason.TeamBack, player.getScene().getId(), player.getPosition()));
        player.sendPacket(new PacketEnterScenePeerNotify(player));

        return true;
    }

    public boolean kickPlayer(Player player, int targetUid) {

        if (!player.getWorld().isMultiplayer() || player.getWorld().getHost() != player) {
            return false;
        }

        Player victim = player.getServer().getPlayerByUid(targetUid);

        if (victim == null || victim == player) {
            return false;
        }

        if (victim.getSceneLoadState() != SceneLoadState.LOADED) {
            return false;
        }

        World world = new World(victim);
        world.addPlayer(victim);

        victim.sendPacket(new PacketPlayerEnterSceneNotify(victim, EnterType.EnterType_ENTER_OTHER, EnterReason.TeamKick, victim.getScene().getId(), victim.getPosition()));
        victim.sendPacket(new PacketEnterScenePeerNotify(victim));
        return true;
    }
}
