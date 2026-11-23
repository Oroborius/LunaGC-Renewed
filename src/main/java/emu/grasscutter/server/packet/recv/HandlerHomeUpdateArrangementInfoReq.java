package emu.grasscutter.server.packet.recv;

import emu.grasscutter.game.home.HomeScene;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.HomeUpdateArrangementInfoReqOuterClass;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.*;

import static emu.grasscutter.net.proto.RetcodeOuterClass.Retcode.*;

@Opcodes(PacketOpcodes.HomeUpdateArrangementInfoReq)
public class HandlerHomeUpdateArrangementInfoReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req =
                HomeUpdateArrangementInfoReqOuterClass.HomeUpdateArrangementInfoReq.parseFrom(payload);

        var player = session.getPlayer();
        if (!(player.getScene() instanceof HomeScene scene) || scene.getWorld().getHost() != player) {
            session.send(new PacketHomeUpdateArrangementInfoRsp(RET_HOME_PLAYER_NOT_IN_SELF_HOME_WORLD_VALUE));
            return;
        }
        if (!req.hasSceneArrangementInfo() || req.getSceneArrangementInfo().getSceneId() != scene.getId()) {
            session.send(new PacketHomeUpdateArrangementInfoRsp(RET_HOME_INVALID_CLIENT_PARAM_VALUE));
            return;
        }

        var homeScene = scene.getSceneItem();

        var roomSceneId = homeScene.getRoomSceneId();
        homeScene.update(req.getSceneArrangementInfo(), session.getPlayer());
        if (roomSceneId != homeScene.getRoomSceneId()) {
            session.getPlayer().getHome().onMainHouseChanged();
        }

        session.getPlayer().getCurHomeWorld().getModuleManager().onUpdateArrangement();
        session.send(new PacketHomeAvatarRewardEventNotify(session.getPlayer()));
        session.send(
                new PacketHomeBasicInfoNotify(session.getPlayer(), session.getPlayer().isInEditMode()));
        session.send(new PacketHomeAvatarTalkFinishInfoNotify(session.getPlayer()));
        session.send(new PacketHomeAvatarSummonAllEventNotify(session.getPlayer()));
        session.send(new PacketHomeMarkPointNotify(session.getPlayer()));

        session.getPlayer().getHome().save();

        session.send(new PacketHomeUpdateArrangementInfoRsp());
    }
}
