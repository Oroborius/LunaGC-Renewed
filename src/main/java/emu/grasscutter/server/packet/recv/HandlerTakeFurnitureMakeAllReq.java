package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.FurnitureMakeSlotOuterClass.FurnitureMakeSlot;
import emu.grasscutter.net.proto.TakeFurnitureMakeAllReqOuterClass.TakeFurnitureMakeAllReq;
import emu.grasscutter.net.proto.TakeFurnitureMakeAllRspOuterClass.TakeFurnitureMakeAllRsp;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes._TakeFurnitureMakeAllReq)
public class HandlerTakeFurnitureMakeAllReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req = TakeFurnitureMakeAllReq.parseFrom(payload);
        var result = session.getPlayer().getFurnitureManager().claim(req.getClaimListList());
        var packet = new BasePacket(PacketOpcodes._TakeFurnitureMakeAllRsp);
        packet.setData(TakeFurnitureMakeAllRsp.newBuilder()
                .setRetcode(result.retcode())
                .addAllOutputItemList(result.output())
                .setFurnitureMakeSlot(FurnitureMakeSlot.newBuilder().addAllFurnitureMakeDataList(result.queue())));
        session.send(packet);
    }
}
