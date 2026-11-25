package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketGachaSimpleInfoNotify;

/** The client opened the wish screen; answer with the wish summary (no new banner marker). */
@Opcodes(PacketOpcodes.GachaOpenWishNotify)
public class HandlerGachaOpenWishNotify extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        session.send(new PacketGachaSimpleInfoNotify(false));
    }
}
