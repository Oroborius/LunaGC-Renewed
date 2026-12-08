package emu.grasscutter.server.packet.send;

import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;

public class PacketOfferingInteractRsp extends BasePacket {
    public PacketOfferingInteractRsp(int retcode, Player player, int offeringId) {
        super(PacketOpcodes.OfferingInteractRsp);
        var response = UnknownFieldSet.newBuilder();
        if (retcode != 0) {
            response.mergeVarintField(4, retcode);
        } else {
            response.mergeLengthDelimitedField(12, PacketPlayerOfferingDataNotify.offeringData(player, offeringId));
        }
        setData(response.build().toByteArray());
    }
}
