package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.*;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketCombineRsp;
import java.util.List;
import java.util.stream.Collectors;

@Opcodes(PacketOpcodes.CombineReq)
public class HandlerCombineReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {

        CombineReqOuterClass.CombineReq parsed = CombineReqOuterClass.CombineReq.parseFrom(payload);

        // SB-43: the 7.0 client sends combine id and count as fields 4 and 8 (order not certain),
        // while the generated proto reads id from 8 and count from 12 (always 0). Take the two
        // values from the wire and use whichever is a known recipe id as the id.
        long[] f = readVarints(payload, 4, 8);
        int a = (int) f[0], b = (int) f[1];
        var recipes = emu.grasscutter.data.GameData.getCombineDataMap();
        int combineId, count;
        if (recipes.containsKey(a) && !recipes.containsKey(b)) {
            combineId = a;
            count = b;
        } else if (recipes.containsKey(b) && !recipes.containsKey(a)) {
            combineId = b;
            count = a;
        } else {
            combineId = parsed.getCombineId();
            count = parsed.getCombineCount();
        }
        if (count <= 0) count = 1;
        emu.grasscutter.Grasscutter.getLogger()
                .info("CombineReq: fields 4={} 8={} -> recipe {} x{}", a, b, combineId, count);
        var req = parsed.toBuilder().setCombineId(combineId).setCombineCount(count).build();

        var result =
                session
                        .getServer()
                        .getCombineSystem()
                        .combineItem(session.getPlayer(), combineId, count);

        if (result == null) {
            return;
        }

        session.send(
                new PacketCombineRsp(
                        req,
                        toItemParamList(result.getMaterial()),
                        // the client multiplies the result by the craft count itself
                        perCraft(result.getResult(), count),
                        List.of(),
                        toItemParamList(result.getBack()),
                        toItemParamList(result.getExtra())));
    }

    private List<ItemParamOuterClass.ItemParam> perCraft(List<ItemParamData> list, int count) {
        return list.stream()
                .map(
                        item ->
                                ItemParamOuterClass.ItemParam.newBuilder()
                                        .setItemId(item.getId())
                                        .setCount(item.getCount() / count)
                                        .build())
                .collect(Collectors.toList());
    }

    private List<ItemParamOuterClass.ItemParam> toItemParamList(List<ItemParamData> list) {
        return list.stream()
                .map(
                        item ->
                                ItemParamOuterClass.ItemParam.newBuilder()
                                        .setItemId(item.getId())
                                        .setCount(item.getCount())
                                        .build())
                .collect(Collectors.toList());
    }

    private static long[] readVarints(byte[] payload, int fa, int fb) throws java.io.IOException {
        long[] out = new long[2];
        var in = com.google.protobuf.CodedInputStream.newInstance(payload);
        while (!in.isAtEnd()) {
            int tag = in.readTag();
            if (tag == (fa << 3)) out[0] = in.readUInt64();
            else if (tag == (fb << 3)) out[1] = in.readUInt64();
            else in.skipField(tag);
        }
        return out;
    }
}
