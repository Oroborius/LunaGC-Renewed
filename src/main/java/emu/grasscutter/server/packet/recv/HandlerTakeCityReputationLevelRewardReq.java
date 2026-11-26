package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.game.hunting.CityReputation;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.CityReputation.*;
import emu.grasscutter.server.game.GameSession;

import static emu.grasscutter.net.proto.RetcodeOuterClass.Retcode.*;

@Opcodes(PacketOpcodes.TakeCityReputationLevelRewardReq)
public final class HandlerTakeCityReputationLevelRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var request = TakeCityReputationLevelRewardReq.parseFrom(payload);
        int cityId = request.getCityId();
        int level = request.getLevel();
        var response = TakeCityReputationLevelRewardRsp.newBuilder().setCityId(cityId).setLevel(level);
        var player = session.getPlayer();

        synchronized (player) {
            var reputation = CityReputation.forPlayer(player, cityId);
            var row = reputation.levels().stream().filter(config -> config.getLevel() == level)
                    .findFirst().orElse(null);
            var reward = row == null ? null : GameData.getRewardDataMap().get(row.getRewardId());
            if (reward == null || level > reputation.level()) {
                response.setRetcode(RET_CITY_REPUTATION_LEVEL_NOT_REACH_VALUE);
            } else if (player.getCityReputationRewardedLevels(cityId).contains(level)) {
                response.setRetcode(RET_CITY_REPUTATION_LEVEL_TAKEN_VALUE);
            } else {
                var items = reward.getRewardItemList().stream().filter(item -> item.getCount() > 0).toList();
                player.getInventory().addItemParamDatas(items, ActionReason.CityReputationLevel);
                player.getCityReputationRewardedLevels(cityId).add(level);
                player.save();
                for (var item : items) {
                    response.addItems(CityReputationRewardItem.newBuilder()
                            .setItemId(item.getId()).setCount(item.getCount()));
                }
            }
        }

        var packet = new BasePacket(PacketOpcodes.TakeCityReputationLevelRewardRsp);
        packet.setData(response.build());
        session.send(packet);
    }
}
