package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;
import java.io.IOException;

@Opcodes(PacketOpcodes.RoleCombatContinueCombatReq)
public final class HandlerRoleCombatContinueCombatReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws IOException {
        var performance = session.getTheaterPerformance();
        if (performance != null) {
            performance.continuePerformance(session.getPlayer());
        }
    }
}
