package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import java.io.ByteArrayOutputStream;

@Opcodes(PacketOpcodes.AnchorPointOpReq)
public class HandlerAnchorPointOpReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var input = CodedInputStream.newInstance(payload);
        int operation = 0;
        int pointId = 0;
        for (int tag; (tag = input.readTag()) != 0; ) {
            switch (tag) {
                case 16 -> operation = input.readUInt32();
                case 80 -> pointId = input.readUInt32();
                default -> input.skipField(tag);
            }
        }

        var player = session.getPlayer();
        var host = player.getWorld() == null ? null : player.getWorld().getHost();
        boolean success = host != null && operation == 1
                && host.getPortableWaypoint().teleport(player, pointId);

        var bytes = new ByteArrayOutputStream();
        var writer = CodedOutputStream.newInstance(bytes);
        writer.writeUInt32(3, pointId);
        writer.writeInt32(10, success ? 0 : Retcode.RET_WIDGET_ANCHOR_POINT_NOT_FOUND_VALUE);
        writer.writeUInt32(13, operation);
        writer.flush();
        var packet = new BasePacket(PacketOpcodes.AnchorPointOpRsp);
        packet.setData(bytes.toByteArray());
        session.send(packet);
    }
}
