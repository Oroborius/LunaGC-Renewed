package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.GetHuntingOfferRewardReqOuterClass.GetHuntingOfferRewardReq;
import emu.grasscutter.net.proto.GetHuntingOfferRewardRspOuterClass.GetHuntingOfferRewardRsp;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.GetHuntingOfferRewardReq)
public class HandlerGetHuntingOfferRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req = GetHuntingOfferRewardReq.parseFrom(payload);
        var manager = session.getPlayer().getHuntingManager();
        var packet = new BasePacket(PacketOpcodes.GetHuntingOfferRewardRsp);
        int retcode = manager.claim(req.getCityId(), req.getHuntingPair());
        packet.setData(GetHuntingOfferRewardRsp.newBuilder()
                .setRetcode(retcode)
                .setCityId(req.getCityId())
                .setHuntingPair(req.getHuntingPair()));
        session.send(packet);
    }
}
