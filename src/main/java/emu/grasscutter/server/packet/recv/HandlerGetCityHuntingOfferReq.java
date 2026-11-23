package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.GetCityHuntingOfferReqOuterClass.GetCityHuntingOfferReq;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.GetCityHuntingOfferReq)
public class HandlerGetCityHuntingOfferReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req = GetCityHuntingOfferReq.parseFrom(payload);
        var manager = session.getPlayer().getHuntingManager();
        var packet = new BasePacket(PacketOpcodes.GetCityHuntingOfferRsp);
        packet.setData(manager.offers(req.getCityId()));
        session.send(packet);
    }
}
