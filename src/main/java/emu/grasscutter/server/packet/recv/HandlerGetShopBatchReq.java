package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.server.game.GameSession;

// 7.0: GetShopBatchReq/Rsp are -59/-60 placeholders ("no 7.0 entry"), so this handler never
// ran and every _GetShopBatchReq (26266) went unanswered. Bind to the real 7.0 ids.
@Opcodes(PacketOpcodes._GetShopBatchReq)
public class HandlerGetShopBatchReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        session.send(new BasePacket(PacketOpcodes._GetShopBatchRsp));
    }
}
