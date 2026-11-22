package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.systems.CombatSequence;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.CombatInvocationsNotifyOuterClass.CombatInvocationsNotify;
import emu.grasscutter.net.proto.CombatInvokeEntryOuterClass.CombatInvokeEntry;
import java.util.List;

public class PacketCombatInvocationsNotify extends BasePacket {

    // Hand out a strictly-increasing client_sequence_id on every forwarded CombatInvocationsNotify.
    // Observed in co-op testing: LunaGC left it 0 and remote avatars stayed frozen; advancing it on
    // each forwarded notify makes them animate.
    public PacketCombatInvocationsNotify(CombatInvokeEntry entry) {
        super(PacketOpcodes.CombatInvocationsNotify, true);

        CombatInvocationsNotify proto =
                CombatInvocationsNotify.newBuilder()
                        .setClientSequenceId(CombatSequence.next())
                        .addInvokeList(entry)
                        .build();

        this.setData(proto);
    }

    public PacketCombatInvocationsNotify(List<CombatInvokeEntry> entries) {
        super(PacketOpcodes.CombatInvocationsNotify, true);

        CombatInvocationsNotify proto =
                CombatInvocationsNotify.newBuilder()
                        .setClientSequenceId(CombatSequence.next())
                        .addAllInvokeList(entries)
                        .build();

        this.setData(proto);
    }
}
