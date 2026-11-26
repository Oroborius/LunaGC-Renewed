package emu.grasscutter.server.packet.recv;

import emu.grasscutter.game.theater.TheaterPerformance;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.RoleCombatStartPerformanceReq)
public final class HandlerRoleCombatStartPerformanceReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var performance = TheaterPerformance.start(session, payload);
        if (performance != null) {
            var previous = session.getTheaterPerformance();
            if (previous != null) {
                previous.removeTrialCast(session.getPlayer());
            }
            session.setTheaterPerformance(performance);
            performance.showTrialCast(session.getPlayer());
            session.send(performance.board());
        }
        session.send(TheaterPerformance.response(
                PacketOpcodes.RoleCombatStartPerformanceRsp, 12, performance != null));
    }
}
