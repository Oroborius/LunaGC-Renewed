package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.GetHomeLevelUpRewardRspOuterClass.GetHomeLevelUpRewardRsp;

public class PacketGetHomeLevelUpRewardRsp extends BasePacket {
    public PacketGetHomeLevelUpRewardRsp(int level, int retcode) {
        super(PacketOpcodes.GetHomeLevelUpRewardRsp);
        this.setData(GetHomeLevelUpRewardRsp.newBuilder().setLevel(level).setRetcode(retcode));
    }
}
