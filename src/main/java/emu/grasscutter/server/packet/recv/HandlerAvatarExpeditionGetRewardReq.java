package emu.grasscutter.server.packet.recv;

import static emu.grasscutter.net.proto.AvatarExpeditionStateOuterClass.AvatarExpeditionState.AvatarExpeditionState_AVATAR_EXPEDITION_FINISH_WAIT_REWARD_VALUE;
import static emu.grasscutter.net.proto.RetcodeOuterClass.Retcode.RET_AVATAR_EXPEDITION_NO_AVATAR_CAN_TAKE_REWARD;

import emu.grasscutter.game.expedition.*;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.AvatarExpeditionGetRewardReqOuterClass.AvatarExpeditionGetRewardReq;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.*;
import java.util.*;

@Opcodes(PacketOpcodes.AvatarExpeditionGetRewardReq)
public class HandlerAvatarExpeditionGetRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        AvatarExpeditionGetRewardReq req = AvatarExpeditionGetRewardReq.parseFrom(payload);
        var player = session.getPlayer();

        ExpeditionInfo expInfo = player.getExpeditionInfo(req.getAvatarGuid());
        if (expInfo == null || expInfo.getState() != AvatarExpeditionState_AVATAR_EXPEDITION_FINISH_WAIT_REWARD_VALUE) {
            session.send(new PacketAvatarExpeditionGetRewardRsp(
                    player.getExpeditionInfo(), RET_AVATAR_EXPEDITION_NO_AVATAR_CAN_TAKE_REWARD));
            return;
        }
        List<GameItem> items = new ArrayList<>();
        List<ExpeditionRewardDataList> expeditionRewardDataLists =
                session
                        .getServer()
                        .getExpeditionSystem()
                        .getExpeditionRewardDataList()
                        .get(expInfo.getExpId());

        if (expeditionRewardDataLists != null) {
            expeditionRewardDataLists.stream()
                    .filter(r -> r.getHourTime() == expInfo.getHourTime())
                    .map(ExpeditionRewardDataList::getRewards)
                    .forEach(items::addAll);
        }

        for (var item : items) {
            item.setCount(item.getCount() + (int) Math.ceil(item.getCount() * expInfo.getRewardBonus()));
        }
        player.getInventory().addItems(items);
        player.sendPacket(new PacketItemAddHintNotify(items, ActionReason.ExpeditionReward));

        player.removeExpeditionInfo(req.getAvatarGuid());
        player.save();
        session.send(new PacketAvatarExpeditionGetRewardRsp(player.getExpeditionInfo()));
    }
}
