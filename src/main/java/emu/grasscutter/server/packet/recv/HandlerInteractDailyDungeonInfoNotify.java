package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketGetDailyDungeonEntryInfoRsp;

/** Sent when the Domains page of the Adventurer Handbook opens: answer with the domain list. */
@Opcodes(PacketOpcodes.InteractDailyDungeonInfoNotify)
public class HandlerInteractDailyDungeonInfoNotify extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var player = session.getPlayer();
        if (player == null) return;
        session.send(new PacketGetDailyDungeonEntryInfoRsp(player, 3));
    }
}
