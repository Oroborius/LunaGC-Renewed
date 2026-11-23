package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.TakeHuntingOfferReqOuterClass.TakeHuntingOfferReq;
import emu.grasscutter.net.proto.TakeHuntingOfferRspOuterClass.TakeHuntingOfferRsp;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.TakeHuntingOfferReq)
public class HandlerTakeHuntingOfferReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req = TakeHuntingOfferReq.parseFrom(payload);
        var manager = session.getPlayer().getHuntingManager();
        var packet = new BasePacket(PacketOpcodes.TakeHuntingOfferRsp);
        int retcode = manager.accept(req.getCityId(), req.getHuntingPair());
        packet.setData(TakeHuntingOfferRsp.newBuilder()
                .setRetcode(retcode)
                .setCityId(req.getCityId())
                .setHuntingPair(req.getHuntingPair()));
        session.send(packet);
    }
}
