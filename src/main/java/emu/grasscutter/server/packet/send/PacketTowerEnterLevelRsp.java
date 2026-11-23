package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.TowerEnterLevelRspOuterClass.TowerEnterLevelRsp;

import java.util.List;

public class PacketTowerEnterLevelRsp extends BasePacket {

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
