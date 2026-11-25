package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.game.systems.ArtifactTransmuterSystem;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

/** Artifact Transmuter state: current cycle, extraction progress and per-set definition counts. */
public final class PacketArtifactTransmuterStateNotify extends BasePacket {
    private static final int FIELD_PROGRESS = 12;
    private static final int FIELD_PROGRESS_FRACTION = 6;
    private static final int FIELD_SCHEDULE_ID = 8;
    private static final int FIELD_EXTRACT_COUNT = 2;
    private static final int FIELD_DEFINED_SET_LIST = 13;
    private static final int FIELD_END_TIME = 15;
    // Defined-set entry
    private static final int FIELD_SET_ID = 9;
    private static final int FIELD_SET_COUNT = 11;

    public PacketArtifactTransmuterStateNotify(ArtifactTransmuterSystem.State state) {
        super(PacketOpcodes.ArtifactTransmuterStateNotify);

        int whole = (int) Math.floor(state.progress);
        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        try {
            if (whole != 0) out.writeUInt32(FIELD_PROGRESS, whole);
            float fraction = (float) (state.progress - whole);
            if (fraction != 0f) out.writeFloat(FIELD_PROGRESS_FRACTION, fraction);
            out.writeUInt32(FIELD_SCHEDULE_ID, state.scheduleId);
            if (state.extractedThisCycle != 0) out.writeUInt32(FIELD_EXTRACT_COUNT, state.extractedThisCycle);
            for (var e :
                    state.definedSets.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                var entry = new ByteArrayOutputStream();
                var eo = CodedOutputStream.newInstance(entry);
                eo.writeUInt32(FIELD_SET_ID, e.getKey());
                eo.writeUInt32(FIELD_SET_COUNT, e.getValue());
                eo.flush();
                out.writeByteArray(FIELD_DEFINED_SET_LIST, entry.toByteArray());
            }
            out.writeUInt32(FIELD_END_TIME, state.cycleEndTime);
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.setData(bytes.toByteArray());
    }
}
