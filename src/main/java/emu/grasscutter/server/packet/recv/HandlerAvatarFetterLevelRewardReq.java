package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.RewardData;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.AvatarFetterLevelRewardReqOuterClass.AvatarFetterLevelRewardReq;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.*;

@Opcodes(PacketOpcodes.AvatarFetterLevelRewardReq)
public class HandlerAvatarFetterLevelRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        AvatarFetterLevelRewardReq req = AvatarFetterLevelRewardReq.parseFrom(payload);
        var player = session.getPlayer();
        long avatarGuid = req.getAvatarGuid();
        int level = req.getFetterLevel();
        var avatar = player.getAvatars().getAvatarByGuid(avatarGuid);
        if (level != 10 || avatar == null || avatar.getFetterLevel() < level) {
            session.send(new PacketAvatarFetterLevelRewardRsp(avatarGuid, level));
            return;
        }

        int rewardId = avatar.getNameCardRewardId();
        RewardData reward = GameData.getRewardDataMap().get(rewardId);
        if (reward == null || reward.getRewardItemList().isEmpty()) {
            session.send(new PacketAvatarFetterLevelRewardRsp(avatarGuid, level));
            return;
        }

        int cardId = reward.getRewardItemList().getFirst().getItemId();
        if (!player.getNameCardList().contains(cardId)) {
            player.getInventory().addItem(cardId, 1, ActionReason.FetterLevelReward);
            if (!player.getNameCardList().contains(cardId)) {
                session.send(new PacketAvatarFetterLevelRewardRsp(avatarGuid, level));
                return;
            }
            session.send(new PacketAvatarFetterDataNotify(avatar));
            session.send(new PacketAvatarDataNotify(player));
        }
        session.send(new PacketAvatarFetterLevelRewardRsp(avatarGuid, level, rewardId));
    }
}
