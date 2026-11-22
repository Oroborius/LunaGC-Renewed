package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.AskAddFriendReqOuterClass.AskAddFriendReq;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.AskAddFriendReq)
public class HandlerAskAddFriendReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        AskAddFriendReq req = AskAddFriendReq.parseFrom(payload);

        int targetUid = req.getTargetUid();
        if (targetUid == 0) {
            // 7.0 client puts target_uid in wire field 1, but this proto maps it to field 9, so the
            // generated getter reads empty. Fall back to the unknown wire field 1.
            var f1 = req.getUnknownFields().getField(1);
            if (f1 != null && !f1.getVarintList().isEmpty()) {
                targetUid = (int) (long) f1.getVarintList().get(0);
            }
        }

        session.getPlayer().getFriendsList().sendFriendRequest(targetUid);
    }
}
