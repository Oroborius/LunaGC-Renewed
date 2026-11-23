package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.HuntingGiveUpReqOuterClass.HuntingGiveUpReq;
import emu.grasscutter.net.proto.HuntingGiveUpRspOuterClass.HuntingGiveUpRsp;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.HuntingGiveUpReq)
public class HandlerHuntingGiveUpReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req = HuntingGiveUpReq.parseFrom(payload);
        var manager = session.getPlayer().getHuntingManager();
        var packet = new BasePacket(PacketOpcodes.HuntingGiveUpRsp);
        int retcode = manager.giveUp(req.getHuntingPair());
        packet.setData(HuntingGiveUpRsp.newBuilder()
                .setRetcode(retcode)
                .setHuntingPair(req.getHuntingPair()));
        session.send(packet);
    }
}
