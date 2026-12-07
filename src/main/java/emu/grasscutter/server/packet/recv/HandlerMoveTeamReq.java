package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;

/** Party setup: drag a team to another slot. Unanswered, the client locks up waiting. */
@Opcodes(PacketOpcodes._MoveTeamReq)
public class HandlerMoveTeamReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var input = CodedInputStream.newInstance(payload);
        int fromTeamId = 0, toTeamId = 0;
        for (int tag; (tag = input.readTag()) != 0; ) {
            switch (tag) {
                case 56 -> fromTeamId = input.readUInt32();   // from_team_id (field 7)
                case 120 -> toTeamId = input.readUInt32();    // to_team_id (field 15)
                default -> input.skipField(tag);
            }
        }
        session.getPlayer().getTeamManager().moveTeam(fromTeamId, toTeamId);
    }
}
