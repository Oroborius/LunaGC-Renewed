package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.GetHomeLevelUpRewardReqOuterClass.GetHomeLevelUpRewardReq;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketGetHomeLevelUpRewardRsp;

@Opcodes(PacketOpcodes.GetHomeLevelUpRewardReq)
public class HandlerGetHomeLevelUpRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var player = session.getPlayer();
        var request = GetHomeLevelUpRewardReq.parseFrom(payload);
        int level = request.getLevel();

        synchronized (player) {
            var config = GameData.getHomeWorldLevelDataMap().get(level);
            var reward = config == null ? null : GameData.getRewardDataMap().get(config.getRewardId());
            if (reward == null || level > player.getHome().getLevel()
                    || player.getHomeRewardedLevels().contains(level)) {
                session.send(new PacketGetHomeLevelUpRewardRsp(level, Retcode.RET_FAIL_VALUE));
                return;
            }

            player.getInventory().addItemParamDatas(reward.getRewardItemList(), ActionReason.GetHomeLevelupReward);
            player.getHomeRewardedLevels().add(level);
            player.getHome().onClaimReward(player);
            player.save();
            session.send(new PacketGetHomeLevelUpRewardRsp(level, Retcode.RET_SUCC_VALUE));
        }
    }
}
