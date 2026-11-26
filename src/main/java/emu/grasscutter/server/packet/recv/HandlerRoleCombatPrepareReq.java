package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.game.theater.TheaterLobby;
import emu.grasscutter.game.theater.TheaterSeason;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import java.io.ByteArrayOutputStream;

@Opcodes(PacketOpcodes.RoleCombatPrepareReq)
public final class HandlerRoleCombatPrepareReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var response = new BasePacket(PacketOpcodes.RoleCombatPrepareRsp);
        var scene = session.getPlayer().getScene();
        if (scene == null || scene.getId() != TheaterLobby.SCENE_ID || TheaterSeason.current().isEmpty()) {
            var bytes = new ByteArrayOutputStream();
            var out = CodedOutputStream.newInstance(bytes);
            out.writeInt32(9, Retcode.RET_FAIL.getNumber());
            out.flush();
            response.setData(bytes.toByteArray());
        }
        session.send(response);
    }
}
