package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.HomeChangeBgmRspOuterClass.HomeChangeBgmRsp;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;

public class PacketHomeChangeBgmRsp extends BasePacket {
    public PacketHomeChangeBgmRsp(Retcode retcode) {
        super(PacketOpcodes.HomeChangeBgmRsp);

        var rsp = HomeChangeBgmRsp.newBuilder().setRetcode(retcode.getNumber()).build();

        this.setData(rsp);
    }
}
