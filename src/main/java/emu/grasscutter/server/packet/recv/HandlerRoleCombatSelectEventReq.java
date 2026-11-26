package emu.grasscutter.server.packet.recv;

import emu.grasscutter.game.theater.TheaterPerformance;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.RoleCombatSelectEventReq)
public final class HandlerRoleCombatSelectEventReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var performance = session.getTheaterPerformance();
        boolean selected = performance != null && performance.selectStage(session.getPlayer(), payload);
        boolean entered = selected && performance.enterStage(session.getPlayer());
        if (entered) {
            session.send(performance.board());
        }
        session.send(TheaterPerformance.response(PacketOpcodes.RoleCombatSelectEventRsp, 13, entered));
    }
}
