package emu.grasscutter.server.packet.recv;

import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.data.GameData;
import emu.grasscutter.game.hunting.CityReputation;
import emu.grasscutter.game.hunting.HuntingManager;
import emu.grasscutter.game.hunting.ReputationRequests;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.CityReputation.*;
import emu.grasscutter.server.game.GameSession;

import static emu.grasscutter.net.proto.RetcodeOuterClass.Retcode.RET_CITY_REPUTATION_NOT_OPEN_VALUE;

@Opcodes(PacketOpcodes.GetCityReputationInfoReq)
public final class HandlerGetCityReputationInfoReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        int cityId = GetCityReputationInfoReq.parseFrom(payload).getCityId();
        var response = GetCityReputationInfoRsp.newBuilder().setCityId(cityId);
        var player = session.getPlayer();

        if (!GameData.getReputationCityDataMap().containsKey(cityId)) {
            response.setRetcode(RET_CITY_REPUTATION_NOT_OPEN_VALUE);
        } else {
            int weeklyBounties = player.getHuntingManager().getWeeklyClaims();
            synchronized (player) {
                var reputation = CityReputation.forPlayer(player, cityId);
                boolean weeklyActivitiesOpen = reputation.level() >= 2;
                response.setInfo(CityReputationInfo.newBuilder()
                        .setLevel(reputation.level())
                        .setExp(reputation.exp())
                        .mergeUnknownFields(UnknownFieldSet.newBuilder()
                                .addField(13, UnknownFieldSet.Field.newBuilder()
                                        .addVarint(HuntingManager.nextRefreshTime()).build())
                                .addField(4, UnknownFieldSet.Field.newBuilder()
                                        .addVarint(ReputationRequests.weeklyAcceptedCount(player)).build())
                                .build())
                        .addAllTakenLevelRewards(player.getCityReputationRewardedLevels(cityId))
                        // The two builders retain their legacy names. The client reads the
                        // bounty summary in field 6 and the exploration summary in field 8.
                        .setExploreInfo(CityReputationExploreInfo.newBuilder()
                                .setIsOpen(weeklyActivitiesOpen)
                                .mergeUnknownFields(UnknownFieldSet.newBuilder()
                                        .addField(1, UnknownFieldSet.Field.newBuilder()
                                                .addVarint(weeklyBounties).build())
                                        .build()))
                        .setHuntInfo(CityReputationHuntInfo.newBuilder().setIsOpen(true))
                        .setRequestInfo(ReputationRequests.board(player, cityId, weeklyActivitiesOpen))
                        .setQuestInfo(CityReputationQuestInfo.newBuilder().setIsOpen(true)));
            }
        }

        var packet = new BasePacket(PacketOpcodes.GetCityReputationInfoRsp);
        packet.setData(response.build());
        session.send(packet);
    }
}
