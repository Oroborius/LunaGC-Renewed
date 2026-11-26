package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import emu.grasscutter.game.widget.ParametricTransformer;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType;
import emu.grasscutter.server.game.GameSession;
import java.io.IOException;
import java.util.HashMap;

@Opcodes(PacketOpcodes.MiracleRingDeliverItemReq)
public class HandlerMiracleRingDeliverItemReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var input = CodedInputStream.newInstance(payload);
        int operation = 0;
        int entityId = 0;
        int gadgetId = 0;
        var materials = new HashMap<Integer, Integer>();
        for (int tag; (tag = input.readTag()) != 0; ) {
            switch (tag) {
                case 104 -> operation = input.readUInt32();
                case 74 -> readMaterial(input.readByteArray(), materials);
                case 112 -> entityId = input.readUInt32();
                case 32 -> gadgetId = input.readUInt32();
                default -> input.skipField(tag);
            }
        }
        var player = session.getPlayer();
        synchronized (player) {
            int result = player.getParametricTransformer().deliver(player, entityId, materials);
            ParametricTransformer.send(player, PacketOpcodes.MiracleRingDeliverItemRsp,
                    12, result, 7, operation, 10, InteractType.InteractType_INTERACT_MIRACLE_RING_VALUE,
                    2, entityId, 5, gadgetId);
        }
    }

    private void readMaterial(byte[] payload, HashMap<Integer, Integer> materials) throws IOException {
        var input = CodedInputStream.newInstance(payload);
        int itemId = 0;
        int count = 0;
        for (int tag; (tag = input.readTag()) != 0; ) {
            switch (tag) {
                case 8 -> itemId = input.readUInt32();
                case 16 -> count = input.readUInt32();
                default -> input.skipField(tag);
            }
        }
        materials.merge(itemId, count, Math::addExact);
    }
}
