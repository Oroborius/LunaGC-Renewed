package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.game.home.HomeScene;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.HomeChangeBgmReqOuterClass;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.*;

@Opcodes(PacketOpcodes.HomeChangeBgmReq)
public class HandlerHomeChangeBgmReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req = HomeChangeBgmReqOuterClass.HomeChangeBgmReq.parseFrom(payload);

        int homeBgmId = req.getBgmId();
        var player = session.getPlayer();
        if (!(player.getScene() instanceof HomeScene scene)
                || scene.getWorld().getHost() != player) {
            session.send(new PacketHomeChangeBgmRsp(Retcode.RET_HOME_BGM_NOT_SUPPORT_BY_CUR_SCENE));
            return;
        }
        if (!GameData.getHomeWorldBgmDataMap().containsKey(homeBgmId)) {
            session.send(new PacketHomeChangeBgmRsp(Retcode.RET_HOME_BGM_ID_NOT_FOUND));
            return;
        }

        var home = player.getHome();
        if (!home.getUnlockedHomeBgmList().contains(homeBgmId)) {
            session.send(new PacketHomeChangeBgmRsp(Retcode.RET_HOME_BGM_NOT_UNLOCKED));
            return;
        }

        scene.getSceneItem().setHomeBgmId(homeBgmId);
        home.save();

        scene.broadcastPacket(new PacketHomeChangeBgmNotify(homeBgmId));
        session.send(new PacketHomeChangeBgmRsp(Retcode.RET_SUCC));
    }
}
