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
import emu.grasscutter.server.packet.send.PacketRoleCombatSeasonInfoNotify;
import java.io.ByteArrayOutputStream;

@Opcodes(PacketOpcodes.RoleCombatOpenBookReq)
public final class HandlerRoleCombatOpenBookReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var response = new BasePacket(PacketOpcodes.RoleCombatOpenBookRsp);
        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        var season = TheaterSeason.current();
        var scene = session.getPlayer().getScene();
        if (scene == null || scene.getId() != TheaterLobby.SCENE_ID || season.isEmpty()) {
            out.writeInt32(2, Retcode.RET_FAIL.getNumber());
        } else {
            out.writeByteArray(13, PacketRoleCombatSeasonInfoNotify.encodeSeason(season.get()));
            var performance = session.getTheaterPerformance();
            out.writeByteArray(14, performance == null ? new byte[0] : performance.encodePerformance());
        }
        out.flush();
        response.setData(bytes.toByteArray());
        session.send(response);
    }
}
