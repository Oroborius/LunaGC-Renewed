package emu.grasscutter.server.packet.send;

import com.google.protobuf.ByteString;
import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.data.GameData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.world.FrostbearingTree;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.util.TreeSet;

public class PacketPlayerOfferingDataNotify extends BasePacket {
    public PacketPlayerOfferingDataNotify(Player player) {
        super(PacketOpcodes.PlayerOfferingDataNotify);
        var ids = new TreeSet<>(player.getOfferingLevels().keySet());
        GameData.getOfferingLevelUpDataMap().values().forEach(data -> ids.add(data.getOfferingId()));

        // The offering list uses field 13 in 7.0.
        var notify = UnknownFieldSet.newBuilder();
        ids.forEach(id -> notify.mergeLengthDelimitedField(13, offeringData(player, id)));
        setData(notify.build().toByteArray());
    }

    // The shared offering entry uses fields 12 (claimed levels), 14 (id), and 15 (level).
    static ByteString offeringData(Player player, int offeringId) {
        var data = UnknownFieldSet.newBuilder()
                .mergeVarintField(14, offeringId)
                .mergeVarintField(15, player.getOfferingLevel(offeringId));
        if (offeringId == FrostbearingTree.OFFERING_ID) {
            player.getFrostbearingRewardsClaimed().forEach(level -> data.mergeVarintField(12, level));
        }
        return data.build().toByteString();
    }
}
