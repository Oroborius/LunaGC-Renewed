package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.game.hunting.ReputationRequests;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;
import java.io.ByteArrayOutputStream;

@Opcodes(PacketOpcodes.AcceptCityReputationRequestReq)
public final class HandlerAcceptCityReputationRequestReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var in = CodedInputStream.newInstance(payload);
        int cityId = 0;
        int requestId = 0;
        for (int tag; (tag = in.readTag()) != 0; ) {
            switch (tag) {
                case 72 -> cityId = in.readUInt32();
                case 88 -> requestId = in.readUInt32();
                default -> in.skipField(tag);
            }
        }

        int retcode = ReputationRequests.accept(session.getPlayer(), cityId, requestId);
        var bytes = new ByteArrayOutputStream(16);
        var out = CodedOutputStream.newInstance(bytes);
        out.writeUInt32(3, cityId);
        if (retcode != 0) {
            out.writeInt32(5, retcode);
        }
        out.writeUInt32(12, requestId);
        out.flush();
        var response = new BasePacket(PacketOpcodes.AcceptCityReputationRequestRsp);
        response.setData(bytes.toByteArray());
        session.send(response);
    }
}
