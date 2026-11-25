package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/** Result of an Artifact Transmuter definition. */
public final class PacketReliquaryOfferDefineRsp extends BasePacket {
    private static final int FIELD_CONFIG_ID = 5;
    private static final int FIELD_RETCODE = 13;
    private static final int FIELD_SCHEDULE_ID = 15;

    public PacketReliquaryOfferDefineRsp(int sequence, int retcode, int configId, int scheduleId) {
        super(PacketOpcodes.ReliquaryOfferDefineRsp, sequence);

        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        try {
            if (configId != 0) out.writeUInt32(FIELD_CONFIG_ID, configId);
            if (retcode != 0) out.writeInt32(FIELD_RETCODE, retcode);
            if (scheduleId != 0) out.writeUInt32(FIELD_SCHEDULE_ID, scheduleId);
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.setData(bytes.toByteArray());
    }
}
