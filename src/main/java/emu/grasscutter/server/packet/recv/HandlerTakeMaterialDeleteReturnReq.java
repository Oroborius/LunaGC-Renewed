package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.server.game.GameSession;

/**
 * SB-30: the client sends TakeMaterialDeleteReturnReq (3613, empty) every time the bag opens and
 * waits for the reply; without one it later builds a dictionary from null (ArgumentNullException
 * popup on the Artifacts / Gadget tabs, then broken input). Answer with an empty reply: retcode 0
 * and no returned materials (the server keeps no delete-return state).
 */
@Opcodes(PacketOpcodes.TakeMaterialDeleteReturnReq)
public class HandlerTakeMaterialDeleteReturnReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        session.send(new BasePacket(PacketOpcodes.TakeMaterialDeleteReturnRsp));
    }
}
