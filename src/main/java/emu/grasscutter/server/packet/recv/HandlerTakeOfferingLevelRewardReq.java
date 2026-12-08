package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import emu.grasscutter.data.GameData;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.world.FrostbearingTree;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketPlayerOfferingDataNotify;
import emu.grasscutter.server.packet.send.PacketTakeOfferingLevelRewardRsp;
import java.util.List;

@Opcodes(PacketOpcodes.TakeOfferingLevelRewardReq)
public class HandlerTakeOfferingLevelRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        int offeringId = 0;
        int level = 0;
        var in = CodedInputStream.newInstance(payload);
        for (int tag = in.readTag(); tag != 0; tag = in.readTag()) {
            switch (tag) {
                case 8 -> offeringId = in.readUInt32();
                case 80 -> level = in.readUInt32();
                default -> in.skipField(tag);
            }
        }

        var player = session.getPlayer();
        synchronized (player) {
            int retcode;
            var data = GameData.getOfferingLevelUpData(offeringId, level);
            if (offeringId != FrostbearingTree.OFFERING_ID || !FrostbearingTree.canOffer(player, offeringId)) {
                retcode = Retcode.RET_OFFERING_NOT_OPEN_VALUE;
            } else if (level < 1 || level > player.getOfferingLevel(offeringId) || data == null) {
                retcode = Retcode.RET_OFFERING_LEVEL_NOT_REACH_VALUE;
            } else if (player.getFrostbearingRewardsClaimed().contains(level)) {
                retcode = Retcode.RET_OFFERING_LEVEL_HAS_TAKEN_VALUE;
            } else {
                var reward = GameData.getRewardDataMap().get(data.getRewardId());
                if (reward != null) {
                    var items = reward.getRewardItemList().stream().filter(item -> item.getCount() > 0).toList();
                    player.getInventory().addItemParamDatas(items, ActionReason.OfferingItem);
                    player.getFrostbearingRewardsClaimed().add(level);
                    player.save();
                    session.send(new PacketTakeOfferingLevelRewardRsp(0, offeringId, level, items));
                    session.send(new PacketPlayerOfferingDataNotify(player));
                    return;
                }
                retcode = Retcode.RET_FAIL_VALUE;
            }
            session.send(new PacketTakeOfferingLevelRewardRsp(retcode, offeringId, level, List.of()));
        }
    }
}
