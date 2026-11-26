package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto._TakeDailyTaskScoreRewardRspOuterClass._TakeDailyTaskScoreRewardRsp;
import java.util.Collection;

public class PacketTakeDailyTaskScoreRewardRsp extends BasePacket {
    public PacketTakeDailyTaskScoreRewardRsp(boolean isClaimDailyAttendance, Collection<GameItem> items, int retcode) {
        super(PacketOpcodes._TakeDailyTaskScoreRewardRsp);

        var response = _TakeDailyTaskScoreRewardRsp.newBuilder()
                .setIsClaimDailyAttendance(isClaimDailyAttendance)
                .setRetcode(retcode);
        for (var item : items) {
            response.addItemList(item.toItemParam());
        }
        this.setData(response.build());
    }
}
