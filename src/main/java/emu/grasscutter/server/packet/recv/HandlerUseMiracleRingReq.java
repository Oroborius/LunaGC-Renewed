package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import emu.grasscutter.game.widget.ParametricTransformer;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.VectorOuterClass.Vector;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.UseMiracleRingReq)
public class HandlerUseMiracleRingReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var player = session.getPlayer();
        var input = CodedInputStream.newInstance(payload);
        int action = 0;
        Position position = player.getPosition().clone();
        Position rotation = player.getRotation().clone();
        for (int tag; (tag = input.readTag()) != 0; ) {
            switch (tag) {
                case 32 -> action = input.readUInt32();
                case 82 -> position = new Position(Vector.parseFrom(input.readByteArray()));
                case 114 -> rotation = new Position(Vector.parseFrom(input.readByteArray()));
                default -> input.skipField(tag);
            }
        }
        synchronized (player) {
            var transformer = player.getParametricTransformer();
            int result = switch (action) {
                case 1 -> transformer.place(player, position, rotation);
                case 2 -> transformer.retrieve(player);
                default -> Retcode.RET_FAIL_VALUE;
            };
            ParametricTransformer.send(player, PacketOpcodes.UseMiracleRingRsp, 2, result, 11, action);
        }
    }
}
