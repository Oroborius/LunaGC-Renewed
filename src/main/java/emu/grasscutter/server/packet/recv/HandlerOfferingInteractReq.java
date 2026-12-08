package emu.grasscutter.server.packet.recv;

import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.game.world.FrostbearingTree;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketOfferingInteractRsp;

@Opcodes(PacketOpcodes.OfferingInteractReq)
public class HandlerOfferingInteractReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var ids = UnknownFieldSet.parseFrom(payload).getField(7).getVarintList();
        int offeringId = ids.isEmpty() ? 0 : ids.getLast().intValue();
        var player = session.getPlayer();
        synchronized (player) {
            boolean available =
                    player.getOfferingLevel(offeringId) > 0 && FrostbearingTree.canOffer(player, offeringId);
            session.send(new PacketOfferingInteractRsp(
                    available ? 0 : Retcode.RET_OFFERING_NOT_OPEN_VALUE, player, offeringId));
        }
    }
}
