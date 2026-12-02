package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.PlayerOfferingRspOuterClass.PlayerOfferingRsp;

public class PacketPlayerOfferingRsp extends BasePacket {
    public PacketPlayerOfferingRsp(int retcode, int offeringId, int level) {
        super(PacketOpcodes.PlayerOfferingRsp);
        this.setData(
                PlayerOfferingRsp.newBuilder()
                        .setRetcode(retcode)
                        .setOfferingData(PacketPlayerOfferingDataNotify.offeringData(offeringId, level))
                        .build());
    }
}
