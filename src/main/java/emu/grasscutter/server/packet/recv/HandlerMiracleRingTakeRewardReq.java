package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import emu.grasscutter.game.widget.ParametricTransformer;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.MiracleRingTakeRewardReq)
public class HandlerMiracleRingTakeRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var input = CodedInputStream.newInstance(payload);
        int entityId = 0;
        for (int tag; (tag = input.readTag()) != 0; ) {
            if (tag == 96) {
                entityId = input.readUInt32();
            } else {
                input.skipField(tag);
            }
        }
        var player = session.getPlayer();
        synchronized (player) {
            int result = player.getParametricTransformer().takeReward(player, entityId);
            ParametricTransformer.send(player, PacketOpcodes.MiracleRingTakeRewardRsp, 11, result);
        }
    }
}
