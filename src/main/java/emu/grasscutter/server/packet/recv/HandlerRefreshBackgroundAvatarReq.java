package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketRefreshBackgroundAvatarRsp;

/** Sent when the party is restored (e.g. at a Statue of The Seven); the client expects an answer. */
@Opcodes(PacketOpcodes.RefreshBackgroundAvatarReq)
public class HandlerRefreshBackgroundAvatarReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        session.send(new PacketRefreshBackgroundAvatarRsp());
    }
}
