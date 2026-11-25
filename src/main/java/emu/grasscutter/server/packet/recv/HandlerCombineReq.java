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

        // WireRemap already moves the 7.0 count (field 4) and avatar guid (field 13) onto the
        // generated proto's numbers before this handler runs, so the parsed values are final.
        int combineId = parsed.getCombineId();
        int count = parsed.getCombineCount();
        if (count <= 0) count = 1;
        emu.grasscutter.Grasscutter.getLogger().info("CombineReq: recipe {} x{}", combineId, count);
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
}
