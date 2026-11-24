package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.IAAMFCHLCGLOuterClass.IAAMFCHLCGL;

public class PacketTakeInvestigationTargetRewardRsp extends BasePacket {

    public PacketTakeInvestigationTargetRewardRsp(int targetId, boolean success) {
        super(PacketOpcodes.TakeInvestigationTargetRewardRsp);

        var proto = IAAMFCHLCGL.newBuilder()
                .setRetcode(success ? Retcode.RET_SUCC_VALUE : Retcode.RET_FAIL_VALUE)
                .setInvestigationId(targetId)
                .build();

        this.setData(proto);
    }
}
