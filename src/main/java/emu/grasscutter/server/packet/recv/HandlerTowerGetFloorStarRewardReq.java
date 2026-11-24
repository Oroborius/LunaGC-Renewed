package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.TowerGetFloorStarRewardReqOuterClass.TowerGetFloorStarRewardReq;
import emu.grasscutter.net.proto.TowerGetFloorStarRewardRspOuterClass.TowerGetFloorStarRewardRsp;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.TowerGetFloorStarRewardReq)
public class HandlerTowerGetFloorStarRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        int floorId = TowerGetFloorStarRewardReq.parseFrom(payload).getFloorId();
        var result = session.getPlayer().getTowerManager().claimFloorStarRewards(floorId);
        var response = new BasePacket(PacketOpcodes.TowerGetFloorStarRewardRsp);
        response.setData(TowerGetFloorStarRewardRsp.newBuilder()
                .setFloorId(floorId)
                .setRetcode(result.getNumber())
                .build());
        session.send(response);
    }
}
