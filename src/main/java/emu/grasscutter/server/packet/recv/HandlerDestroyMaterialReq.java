package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.DestroyMaterialReqOuterClass.DestroyMaterialReq;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.DestroyMaterialReq)
public class HandlerDestroyMaterialReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        DestroyMaterialReq req = DestroyMaterialReq.parseFrom(payload);
        // SB-33 diagnostics: the raw layout, to check it against the proto (list=3, guid=6, count=4).
        emu.grasscutter.Grasscutter.getLogger()
                .info(
                        "DestroyMaterialReq: {} item(s) parsed, raw fields=[{}], hex={}, items={}",
                        req.getMaterialListCount(),
                        emu.grasscutter.server.game.GameServerPacketHandler.describeWire(payload),
                        java.util.HexFormat.of().formatHex(payload),
                        req.getMaterialListList().stream()
                                .map(m -> m.getGuid() + "x" + m.getCount())
                                .toList());

        // SB-33: the 7.0 client puts the list in field 11 and each entry as {count = 2, guid = 14}
        // (seen on the wire: 5a 0a | 10 01 | 70 <guid>), while the generated proto expects
        // {list = 3: guid = 6, count = 4}. Read the 7.0 layout when the old one yields nothing.
        var materials = req.getMaterialListList();
        if (materials.isEmpty()) {
            materials = parse70Layout(payload);
        }

        // Delete items
        session.getServer().getInventorySystem().destroyMaterial(session.getPlayer(), materials);
    }

    private static java.util.List<emu.grasscutter.net.proto.MaterialInfoOuterClass.MaterialInfo>
            parse70Layout(byte[] payload) throws java.io.IOException {
        var out =
                new java.util.ArrayList<emu.grasscutter.net.proto.MaterialInfoOuterClass.MaterialInfo>();
        var in = com.google.protobuf.CodedInputStream.newInstance(payload);
        while (!in.isAtEnd()) {
            int tag = in.readTag();
            if (tag == ((11 << 3) | 2)) {
                var entry = in.readBytes().newCodedInput();
                long guid = 0;
                int count = 0;
                while (!entry.isAtEnd()) {
                    int t = entry.readTag();
                    if (t == ((14 << 3) | 0)) guid = entry.readUInt64();
                    else if (t == ((2 << 3) | 0)) count = entry.readUInt32();
                    else entry.skipField(t);
                }
                if (guid != 0) {
                    out.add(
                            emu.grasscutter.net.proto.MaterialInfoOuterClass.MaterialInfo.newBuilder()
                                    .setGuid(guid)
                                    .setCount(count)
                                    .build());
                }
            } else {
                in.skipField(tag);
            }
        }
        return out;
    }
}
