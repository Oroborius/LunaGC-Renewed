package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.TowerBuffSelectRspOuterClass.TowerBuffSelectRsp;

public class PacketTowerBuffSelectRsp extends BasePacket {
    public PacketTowerBuffSelectRsp(int buffId, Retcode result) {
        super(PacketOpcodes.TowerBuffSelectRsp);
        setData(TowerBuffSelectRsp.newBuilder().setTowerBuffId(buffId).setRetcode(result.getNumber()));
    }
}
