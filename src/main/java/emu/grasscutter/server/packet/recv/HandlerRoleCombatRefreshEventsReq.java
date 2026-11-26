package emu.grasscutter.server.packet.recv;

import emu.grasscutter.game.theater.TheaterLobby;
import emu.grasscutter.game.theater.TheaterPerformance;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.RoleCombatRefreshEventsReq)
public final class HandlerRoleCombatRefreshEventsReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var performance = session.getTheaterPerformance();
        boolean available = performance != null && session.getPlayer().getSceneId() == TheaterLobby.SCENE_ID;
        if (available) {
            session.send(performance.refreshEvents());
        }
        session.send(TheaterPerformance.response(PacketOpcodes.RoleCombatRefreshEventsRsp, 12, available));
    }
}
