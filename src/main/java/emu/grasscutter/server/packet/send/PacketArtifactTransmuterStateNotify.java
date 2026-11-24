package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;

public final class PacketArtifactTransmuterStateNotify extends BasePacket {
    private static final long CYCLE_START = Instant.parse("2026-08-12T04:00:00Z").getEpochSecond();
    private static final long CYCLE_SECONDS = Duration.ofDays(42).toSeconds();

    public PacketArtifactTransmuterStateNotify() {
        super(PacketOpcodes.ArtifactTransmuterStateNotify);

        long elapsed = Math.max(0, Instant.now().getEpochSecond() - CYCLE_START);
        int cycleId = Math.toIntExact(elapsed / CYCLE_SECONDS + 1);
        long cycleEnd = CYCLE_START + cycleId * CYCLE_SECONDS;
        var bytes = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(bytes);
        try {
            output.writeUInt32(8, cycleId);
            output.writeUInt32(15, (int) cycleEnd);
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.setData(bytes.toByteArray());
    }
}
