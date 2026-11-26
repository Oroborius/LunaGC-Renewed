package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketGetRecentMpPlayerListRsp;
import java.io.IOException;

@Opcodes(PacketOpcodes.GetRecentMpPlayerListReq)
public class HandlerGetRecentMpPlayerListReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws IOException {
        session.send(new PacketGetRecentMpPlayerListRsp(session.getPlayer()));
    }
}
