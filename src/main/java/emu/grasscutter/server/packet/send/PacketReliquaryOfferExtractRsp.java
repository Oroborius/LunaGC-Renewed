package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

/** Result of an Artifact Transmuter extraction; echoes the offered artifacts and materials. */
public final class PacketReliquaryOfferExtractRsp extends BasePacket {
    private static final int FIELD_GUID_LIST = 3;
    private static final int FIELD_RETCODE = 8;
    private static final int FIELD_SCHEDULE_ID = 9;
    private static final int FIELD_ITEM_LIST = 13;

    public PacketReliquaryOfferExtractRsp(
            int sequence, int retcode, int scheduleId, List<Long> guids, List<ItemParamData> items) {
        super(PacketOpcodes.ReliquaryOfferExtractRsp, sequence);

        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        try {
            if (!guids.isEmpty()) {
                int size = 0;
                for (long guid : guids) size += CodedOutputStream.computeUInt64SizeNoTag(guid);
                out.writeTag(FIELD_GUID_LIST, com.google.protobuf.WireFormat.WIRETYPE_LENGTH_DELIMITED);
                out.writeUInt32NoTag(size);
                for (long guid : guids) out.writeUInt64NoTag(guid);
            }
            if (retcode != 0) out.writeInt32(FIELD_RETCODE, retcode);
            if (scheduleId != 0) out.writeUInt32(FIELD_SCHEDULE_ID, scheduleId);
            for (var item : items) {
                var entry = new ByteArrayOutputStream();
                var eo = CodedOutputStream.newInstance(entry);
                if (item.getId() != 0) eo.writeUInt32(1, item.getId());
                if (item.getCount() != 0) eo.writeUInt32(2, item.getCount());
                eo.flush();
                out.writeByteArray(FIELD_ITEM_LIST, entry.toByteArray());
            }
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.setData(bytes.toByteArray());
    }
}
