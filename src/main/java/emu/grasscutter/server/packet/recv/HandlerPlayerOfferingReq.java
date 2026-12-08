package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.world.FrostbearingTree;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.data.ScriptArgs;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketPlayerOfferingDataNotify;
import emu.grasscutter.server.packet.send.PacketPlayerOfferingRsp;
import java.util.Arrays;

/** Raises a world offering by one level in exchange for its configured items. */
@Opcodes(PacketOpcodes.PlayerOfferingReq)
public class HandlerPlayerOfferingReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        // PlayerOfferingReq { uint32 offering_id = 1; }
        int offeringId = 0;
        var in = CodedInputStream.newInstance(payload);
        for (int tag = in.readTag(); tag != 0; tag = in.readTag()) {
            if (tag == 8) offeringId = in.readUInt32();
            else in.skipField(tag);
        }

        var player = session.getPlayer();
        synchronized (player) {
            int level = player.getOfferingLevel(offeringId);
            if (level == 0 || !FrostbearingTree.canOffer(player, offeringId)) {
                session.send(new PacketPlayerOfferingRsp(Retcode.RET_OFFERING_NOT_OPEN_VALUE, player, offeringId));
                return;
            }
            var next = GameData.getOfferingLevelUpData(offeringId, level + 1);
            if (next == null) {
                session.send(new PacketPlayerOfferingRsp(Retcode.RET_OFFERING_LEVEL_LIMIT_VALUE, player, offeringId));
                return;
            }

            var cost = next.getConsumeItemConfigVec() == null
                    ? new ItemParamData[0]
                    : Arrays.stream(next.getConsumeItemConfigVec()).filter(c -> c != null && c.getId() > 0 && c.getCount() > 0)
                            .toArray(ItemParamData[]::new);
            if (!player.getInventory().canPayItems(cost)) {
                session.send(new PacketPlayerOfferingRsp(Retcode.RET_ITEM_COUNT_NOT_ENOUGH_VALUE, player, offeringId));
                return;
            }

            // The player and the items are separate documents. Store the level first, then take the
            // cost and grant: a crash in between can leave the cost unpaid or a reward ungiven, but
            // never takes items without the level or grants a reward twice.
            player.setOfferingLevel(offeringId, level + 1);
            boolean stored = DatabaseHelper.saveGameNow(player);
            if (!stored || (cost.length > 0 && !player.getInventory().payItems(cost))) {
                player.setOfferingLevel(offeringId, level);
                player.save();
                session.send(new PacketPlayerOfferingRsp(Retcode.RET_FAIL_VALUE, player, offeringId));
                return;
            }
            level++;
            if (offeringId != FrostbearingTree.OFFERING_ID) {
                var reward = GameData.getRewardDataMap().get(next.getRewardId());
                if (reward != null) {
                    var items = reward.getRewardItemList().stream().filter(i -> i.getCount() > 0).toList();
                    player.getInventory().addItemParamDatas(items, ActionReason.OfferingItem);
                }
            }
            player.save();

            session.send(new PacketPlayerOfferingRsp(0, player, offeringId));
            session.send(new PacketPlayerOfferingDataNotify(player));

            // Let the offering's group react (the Frostbearing Tree swaps its look per level).
            var scene = player.getScene();
            if (scene != null && scene.getScriptManager() != null) {
                final int id = offeringId;
                final int newLevel = level;
                scene.getEntities().values().stream()
                        .filter(e -> e instanceof EntityGadget g
                                && g.getMetaGadget() != null
                                && g.getMetaGadget().offering_config != null
                                && g.getMetaGadget().offering_config.offering_id == id)
                        .map(e -> ((EntityGadget) e).getGroupId())
                        .distinct()
                        .forEach(groupId -> scene.getScriptManager().callEvent(
                                new ScriptArgs(groupId, EventType.EVENT_OFFERING_LEVELUP, id, newLevel)));
            }
        }
    }
}
