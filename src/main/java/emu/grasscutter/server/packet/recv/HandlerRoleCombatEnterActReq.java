package emu.grasscutter.server.packet.recv;

import emu.grasscutter.game.theater.TheaterPerformance;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.RoleCombatEnterActReq)
public final class HandlerRoleCombatEnterActReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var performance = session.getTheaterPerformance();
        boolean entered = performance != null && performance.enterAct(session.getPlayer(), payload);
        session.send(TheaterPerformance.response(PacketOpcodes.RoleCombatEnterActRsp, 13, entered));
    }
}
