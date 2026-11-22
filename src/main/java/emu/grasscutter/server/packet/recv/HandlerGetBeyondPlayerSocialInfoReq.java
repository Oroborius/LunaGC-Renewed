package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.server.game.GameSession;

// 7.0: bound to the real ids (6739 -> 5998) instead of the -61/-62 placeholders; client logged
// "Beyond Social Info Expired!" because this Rsp never arrived.
@Opcodes(PacketOpcodes._GetBeyondPlayerSocialInfoReq)
public class HandlerGetBeyondPlayerSocialInfoReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        session.send(new BasePacket(PacketOpcodes._GetBeyondPlayerSocialInfoRsp));
    }
}
