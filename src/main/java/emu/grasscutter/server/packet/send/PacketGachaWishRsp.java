package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.GachaWishRspOuterClass.GachaWishRsp;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;

public class PacketGachaWishRsp extends BasePacket {

    public PacketGachaWishRsp(
            int gachaType, int scheduleId, int itemId, int progress, int maxProgress, Retcode retcode) {
        super(PacketOpcodes.GachaWishRsp);

        GachaWishRsp proto =
                GachaWishRsp.newBuilder()
                        .setGachaType(gachaType)
                        .setGachaScheduleId(scheduleId)
                        .setWishItemId(itemId)
                        .setWishProgress(progress)
                        .setWishMaxProgress(maxProgress)
                        .setRetcode(retcode.getNumber())
                        .build();

        this.setData(proto);
    }
}
