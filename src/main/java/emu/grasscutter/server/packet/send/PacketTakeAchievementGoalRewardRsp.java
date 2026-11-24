package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.*;
import java.util.List;

public class PacketTakeAchievementGoalRewardRsp extends BasePacket {
    public PacketTakeAchievementGoalRewardRsp(RetcodeOuterClass.Retcode retcode) {
        super(PacketOpcodes.TakeAchievementGoalRewardRsp);
        this.setData(
                TakeAchievementGoalRewardRspOuterClass.TakeAchievementGoalRewardRsp.newBuilder()
                        .setRetcode(retcode.getNumber())
                        .build());
    }

    public PacketTakeAchievementGoalRewardRsp(
            List<Integer> ids, List<ItemParamOuterClass.ItemParam> items) {
        super(PacketOpcodes.TakeAchievementGoalRewardRsp);

        var rsp =
                TakeAchievementGoalRewardRspOuterClass.TakeAchievementGoalRewardRsp.newBuilder()
                        .addAllIdList(ids)
                        .addAllItemList(items)
                        .build();

        this.setData(rsp);
    }
}
