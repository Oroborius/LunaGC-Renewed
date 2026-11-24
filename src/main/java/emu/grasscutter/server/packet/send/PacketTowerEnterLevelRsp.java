package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.TowerEnterLevelRspOuterClass.TowerEnterLevelRsp;

import java.util.List;

public class PacketTowerEnterLevelRsp extends BasePacket {

    public PacketTowerEnterLevelRsp(Retcode retcode) {
        super(PacketOpcodes.TowerEnterLevelRsp);
        this.setData(TowerEnterLevelRsp.newBuilder().setRetcode(retcode.getNumber()));
    }

    public PacketTowerEnterLevelRsp(int floorId, int levelIndex, List<Integer> buffChoices) {
        super(PacketOpcodes.TowerEnterLevelRsp);

        TowerEnterLevelRsp proto =
                TowerEnterLevelRsp.newBuilder()
                        .setFloorId(floorId)
                        .setLevelIndex(levelIndex)
                        .addAllTowerBuffIdList(buffChoices)
                        .build();

        this.setData(proto);
    }
}
