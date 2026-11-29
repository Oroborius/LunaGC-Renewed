package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.NpcTalkRspOuterClass.NpcTalkRsp;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;

public class PacketNpcTalkRsp extends BasePacket {
    public PacketNpcTalkRsp(int npcEntityId, int curTalkId, int entityId) {
        this(npcEntityId, curTalkId, entityId, Retcode.RET_SUCC);
    }

    public PacketNpcTalkRsp(int npcEntityId, int curTalkId, int entityId, Retcode retcode) {
        super(PacketOpcodes.NpcTalkRsp);

        NpcTalkRsp p =
                NpcTalkRsp.newBuilder()
                        .setNpcEntityId(npcEntityId)
                        .setCurTalkId(curTalkId)
                        .setEntityId(entityId)
                        .setRetcode(retcode.getNumber())
                        .build();

        this.setData(p);
    }
}
