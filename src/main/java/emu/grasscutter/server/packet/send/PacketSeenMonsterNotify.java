package emu.grasscutter.server.packet.send;

import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.util.Set;

public class PacketSeenMonsterNotify extends BasePacket {
    public PacketSeenMonsterNotify(Set<Integer> monsterIds) {
        this(PacketOpcodes.AllSeenMonsterNotify, 12, monsterIds);
    }

    public PacketSeenMonsterNotify(int monsterId) {
        this(PacketOpcodes.AddSeenMonsterNotify, 4, Set.of(monsterId));
    }

    private PacketSeenMonsterNotify(int opcode, int field, Set<Integer> monsterIds) {
        super(opcode);
        var ids = UnknownFieldSet.Field.newBuilder();
        monsterIds.forEach(ids::addVarint);
        setData(UnknownFieldSet.newBuilder().addField(field, ids.build()).build().toByteArray());
    }
}
