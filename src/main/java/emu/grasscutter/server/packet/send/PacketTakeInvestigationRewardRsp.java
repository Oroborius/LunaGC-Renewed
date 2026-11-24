package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.IAAMFCHLCGLOuterClass.IAAMFCHLCGL;

public class PacketTakeInvestigationRewardRsp extends BasePacket {

    public PacketTakeInvestigationRewardRsp(int investigationId, boolean success) {
        super(PacketOpcodes.TakeInvestigationRewardRsp);

        var proto = IAAMFCHLCGL.newBuilder()
                .setRetcode(success ? Retcode.RET_SUCC_VALUE : Retcode.RET_FAIL_VALUE)
                .setInvestigationId(investigationId)
                .build();

        this.setData(proto);
    }
}
