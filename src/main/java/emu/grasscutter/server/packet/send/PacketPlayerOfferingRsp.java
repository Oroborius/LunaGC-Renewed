package emu.grasscutter.server.packet.send;

import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;

public class PacketPlayerOfferingRsp extends BasePacket {
    public PacketPlayerOfferingRsp(int retcode, Player player, int offeringId) {
        super(PacketOpcodes.PlayerOfferingRsp);
        var response = UnknownFieldSet.newBuilder()
                .mergeLengthDelimitedField(13, PacketPlayerOfferingDataNotify.offeringData(player, offeringId));
        if (retcode != 0) response.mergeVarintField(14, retcode);
        setData(response.build().toByteArray());
    }
}
