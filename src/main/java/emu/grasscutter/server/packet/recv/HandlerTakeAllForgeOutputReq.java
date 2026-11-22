package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.server.game.GameSession;

/** SB-40: "Claim All" at the forge. Empty request, identified on the 7.0 wire as opcode 25566. */
@Opcodes(PacketOpcodes.TakeAllForgeOutputReq)
public class HandlerTakeAllForgeOutputReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        session.getPlayer().getForgingManager().handleTakeAllForgeOutputReq();
    }
}
