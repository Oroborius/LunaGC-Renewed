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

@Opcodes(PacketOpcodes.CancelCityReputationRequestReq)
public final class HandlerCancelCityReputationRequestReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var in = CodedInputStream.newInstance(payload);
        int cityId = 0;
        int requestId = 0;
        for (int tag; (tag = in.readTag()) != 0; ) {
            switch (tag) {
                case 88 -> cityId = in.readUInt32();
                case 40 -> requestId = in.readUInt32();
                default -> in.skipField(tag);
            }
        }

        int retcode = ReputationRequests.cancel(session.getPlayer(), cityId, requestId);
        var bytes = new ByteArrayOutputStream(16);
        var out = CodedOutputStream.newInstance(bytes);
        out.writeUInt32(5, cityId);
        if (retcode != 0) {
            out.writeInt32(3, retcode);
        }
        out.writeUInt32(10, requestId);
        out.flush();
        var response = new BasePacket(PacketOpcodes.CancelCityReputationRequestRsp);
        response.setData(bytes.toByteArray());
        session.send(response);
    }
}
