package emu.grasscutter.server.packet.send;

import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.util.Set;

public class PacketMetNpcIdListNotify extends BasePacket {
    public PacketMetNpcIdListNotify(Set<Integer> npcIds) {
        super(PacketOpcodes.MetNpcIdListNotify);

        var ids = UnknownFieldSet.Field.newBuilder();
        npcIds.forEach(ids::addVarint);
        setData(UnknownFieldSet.newBuilder().addField(10, ids.build()).build().toByteArray());
    }
}
