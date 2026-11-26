package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import emu.grasscutter.game.theater.TheaterPerformance;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.RoleCombatSelectRewardAvatarReq)
public final class HandlerRoleCombatSelectRewardAvatarReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var input = CodedInputStream.newInstance(payload);
        int index = 0;
        for (int tag; (tag = input.readTag()) != 0; ) {
            if (tag == 88) {
                index = input.readInt32();
            } else {
                input.skipField(tag);
            }
        }
        var performance = session.getTheaterPerformance();
        long avatarGuid = performance == null ? 0 : performance.recruitAlternate(session.getPlayer(), index);
        session.send(TheaterPerformance.recruitResponse(avatarGuid));
    }
}
