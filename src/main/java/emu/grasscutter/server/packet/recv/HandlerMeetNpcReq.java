package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.data.GameData;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

@Opcodes(PacketOpcodes.MeetNpcReq)
public class HandlerMeetNpcReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws IOException {
        var input = CodedInputStream.newInstance(payload);
        int npcId = 0;
        while (!input.isAtEnd()) {
            int tag = input.readTag();
            if (tag == 120) {
                npcId = input.readUInt32();
            } else if (!input.skipField(tag)) {
                break;
            }
        }

        var player = session.getPlayer();
        boolean valid = GameData.getNpcFirstMetDataMap().containsKey(npcId);
        if (valid && player.meetNpc(npcId)) {
            player.save();
        }

        var bytes = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(bytes);
        output.writeUInt32(6, npcId);
        if (!valid) {
            output.writeInt32(14, Retcode.RET_NPC_NOT_EXIST_VALUE);
        }
        output.flush();
        var response = new BasePacket(PacketOpcodes.MeetNpcRsp);
        response.setData(bytes.toByteArray());
        session.send(response);
    }
}
