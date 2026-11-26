package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.expedition.ExpeditionInfo;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.AvatarExpeditionGetRewardRspOuterClass.AvatarExpeditionGetRewardRsp;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto._AvatarExpeditionRewardInfoOuterClass._AvatarExpeditionRewardInfo;
import java.util.Map;

public class PacketAvatarExpeditionGetRewardRsp extends BasePacket {
    public PacketAvatarExpeditionGetRewardRsp(
            Map<Long, ExpeditionInfo> expeditionInfo, _AvatarExpeditionRewardInfo reward) {
        this(expeditionInfo, Retcode.RET_SUCC, reward);
    }

    public PacketAvatarExpeditionGetRewardRsp(
            Map<Long, ExpeditionInfo> expeditionInfo, Retcode retcode) {
        this(expeditionInfo, retcode, null);
    }

    private PacketAvatarExpeditionGetRewardRsp(
            Map<Long, ExpeditionInfo> expeditionInfo, Retcode retcode, _AvatarExpeditionRewardInfo reward) {
        super(PacketOpcodes.AvatarExpeditionGetRewardRsp);

        AvatarExpeditionGetRewardRsp.Builder proto = AvatarExpeditionGetRewardRsp.newBuilder()
                .setRetcode(retcode.getNumber());
        expeditionInfo.forEach((key, e) -> proto.putExpeditionInfoMap(key, e.toProto()));

        if (reward != null) {
            proto.addExpeditionRewardList(reward);
        }
        this.setData(proto.build());
    }
}
