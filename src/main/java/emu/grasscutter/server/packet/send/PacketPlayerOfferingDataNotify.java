package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.PlayerOfferingDataNotifyOuterClass.PlayerOfferingDataNotify;
import emu.grasscutter.net.proto.PlayerOfferingDataOuterClass.PlayerOfferingData;

public class PacketPlayerOfferingDataNotify extends BasePacket {
    public PacketPlayerOfferingDataNotify(Player player) {
        super(PacketOpcodes.PlayerOfferingDataNotify);
        var proto = PlayerOfferingDataNotify.newBuilder();
        var ids = new java.util.TreeSet<Integer>(player.getOfferingLevels().keySet());
        emu.grasscutter.data.GameData.getOfferingLevelUpDataMap().values()
                .forEach(d -> ids.add(d.getOfferingId()));
        ids.forEach(id -> proto.addOfferingDataList(offeringData(id, player.getOfferingLevel(id))));
        this.setData(proto.build());
    }

    public static PlayerOfferingData offeringData(int offeringId, int level) {
        return PlayerOfferingData.newBuilder().setOfferingId(offeringId).setLevel(level).build();
    }
}
