package emu.grasscutter.server.packet.recv;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.ItemGivingReqOuterClass.ItemGivingReq;
import emu.grasscutter.server.game.GameServerPacketHandler;
import emu.grasscutter.server.game.GameSession;
import java.util.*;

@Opcodes(PacketOpcodes.ItemGivingReq)
public final class HandlerItemGivingReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req = ItemGivingReq.parseFrom(payload);

        var player = session.getPlayer();
        var inventory = player.getInventory();

        // Diagnostics: the raw layout, to check it against the proto
        // (item_param_list = 6 {item_id = 1, count = 2}, item_guid_count_map = 8, giving_id = 10).
        Grasscutter.getLogger()
                .info(
                        "ItemGivingReq from {}: givingId={}, params={}, guidCounts={}, raw fields=[{}], hex={}",
                        player.getUid(),
                        req.getGivingId(),
                        req.getItemParamListList().stream()
                                .map(p -> p.getItemId() + "x" + p.getCount())
                                .toList(),
                        req.getItemGuidCountMapMap(),
                        GameServerPacketHandler.describeWire(payload),
                        HexFormat.of().formatHex(payload));

        // Collect the offered items as item ID -> count. Prefer the item list; fall back to the
        // guid map only when the list is empty, so an item sent both ways is not counted twice.
        var offered = new LinkedHashMap<Integer, Integer>();
        req.getItemParamListList().stream()
                .filter(param -> param.getItemId() != 0 && param.getCount() > 0)
                .forEach(param -> offered.merge(param.getItemId(), param.getCount(), Integer::sum));
        if (offered.isEmpty()) {
            req.getItemGuidCountMapMap()
                    .forEach(
                            (guid, count) -> {
                                var item = inventory.getItemByGuid(guid);
                                if (item == null || count <= 0) {
                                    Grasscutter.getLogger()
                                            .warn("ItemGivingReq: unknown item guid {} (count {}).", guid, count);
                                    return;
                                }
                                offered.merge(item.getItemId(), count, Integer::sum);
                            });
        }

        player.getQuestManager().handleGiveItems(req.getGivingId(), offered);
    }
}
