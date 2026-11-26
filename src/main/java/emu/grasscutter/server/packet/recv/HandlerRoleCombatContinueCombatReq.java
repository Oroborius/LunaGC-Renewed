package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.RoleCombatContinueCombatReq)
public final class HandlerRoleCombatContinueCombatReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) {
        var performance = session.getTheaterPerformance();
        if (performance != null) {
            performance.continueCombat(session.getPlayer());
        }
    }
}
