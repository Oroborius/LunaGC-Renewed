package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.TakePlayerLevelRewardReqOuterClass.TakePlayerLevelRewardReq;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketTakePlayerLevelRewardRsp;
import java.util.Set;

@Opcodes(PacketOpcodes.TakePlayerLevelRewardReq)
public class HandlerTakePlayerLevelRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        Player player = session.getPlayer();
        int level = TakePlayerLevelRewardReq.parseFrom(payload).getLevel();
        synchronized (player) {
            var levelData = GameData.getPlayerLevelDataMap().get(level);
            Set<Integer> rewardedLevels = player.getRewardedLevels();
            if (!player.getProgressManager().hasCompletedGuildIntroduction()
                    || levelData == null || level > player.getLevel() || rewardedLevels.contains(level)) {
                session.send(new PacketTakePlayerLevelRewardRsp(level, 0));
                return;
            }

            var reward = GameData.getRewardDataMap().get(levelData.getRewardId());
            if (reward == null) {
                session.send(new PacketTakePlayerLevelRewardRsp(level, 0));
                return;
            }

            player.getInventory().addItemParamDatas(
                    reward.getRewardItemList(), ActionReason.PlayerUpgradeReward);
            rewardedLevels.add(level);
            player.setRewardedLevels(rewardedLevels);
            player.save();
            session.send(new PacketTakePlayerLevelRewardRsp(level, levelData.getRewardId()));
        }
    }
}
