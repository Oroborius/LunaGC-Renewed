package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.DungeonEntryBlockReasonOuterClass.DungeonEntryBlockReason;
import emu.grasscutter.net.proto.DungeonEntryCondOuterClass.DungeonEntryCond;
import emu.grasscutter.net.proto.GetDungeonEntryExploreConditionRspOuterClass.GetDungeonEntryExploreConditionRsp;

public class PacketGetDungeonEntryExploreConditionRsp extends BasePacket {
    public PacketGetDungeonEntryExploreConditionRsp(DungeonEntryBlockReason reason, int requirement) {
        super(PacketOpcodes.GetDungeonEntryExploreConditionRsp);
        this.setData(GetDungeonEntryExploreConditionRsp.newBuilder()
                .setDungeonEntryCond(DungeonEntryCond.newBuilder()
                        .setCondReason(reason)
                        .setParam1(requirement))
                .build());
    }
}
