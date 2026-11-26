package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.data.GameData;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketSeenMonsterNotify;
import java.io.IOException;

@Opcodes(PacketOpcodes.SeeMonsterReq)
public class HandlerSeeMonsterReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws IOException {
        var input = CodedInputStream.newInstance(payload);
        int monsterId = 0;
        while (!input.isAtEnd()) {
            int tag = input.readTag();
            if (tag == 8) {
                monsterId = input.readUInt32();
            } else if (!input.skipField(tag)) {
                break;
            }
        }

        var response = new BasePacket(PacketOpcodes.SeeMonsterRsp);
        if (!GameData.getMonsterDataMap().containsKey(monsterId)) {
            var retcode = UnknownFieldSet.Field.newBuilder()
                    .addVarint(Retcode.RET_MONSTER_NOT_EXIST_VALUE);
            response.setData(UnknownFieldSet.newBuilder().addField(2, retcode.build()).build().toByteArray());
        } else {
            var player = session.getPlayer();
            if (player.seeMonster(monsterId)) {
                player.save();
                session.send(new PacketSeenMonsterNotify(monsterId));
            }
        }
        session.send(response);
    }
}
