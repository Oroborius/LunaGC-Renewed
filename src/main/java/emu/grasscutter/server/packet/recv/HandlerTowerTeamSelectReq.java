package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.TowerTeamOuterClass.TowerTeam;
import emu.grasscutter.net.proto.TowerTeamSelectReqOuterClass.TowerTeamSelectReq;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketTowerTeamSelectRsp;

@Opcodes(PacketOpcodes.TowerTeamSelectReq)
public class HandlerTowerTeamSelectReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        TowerTeamSelectReq req = TowerTeamSelectReq.parseFrom(payload);

        var towerManager = session.getPlayer().getTowerManager();
        if (!towerManager.canSelectFloor(req.getFloorId())) {
            session.send(new PacketTowerTeamSelectRsp(Retcode.RET_TOWER_FLOOR_NOT_OPEN));
            return;
        }

        var towerTeams = req.getTowerTeamListList().stream()
                .map(TowerTeam::getAvatarGuidListList)
                .toList();

        towerManager.teamSelect(req.getFloorId(), towerTeams);

        session.send(new PacketTowerTeamSelectRsp(Retcode.RET_SUCC));
    }
}
