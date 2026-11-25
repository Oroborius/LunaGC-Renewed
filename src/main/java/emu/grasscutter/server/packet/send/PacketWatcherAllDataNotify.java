package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collection;

/** Lists the watchers (unfinished achievement ids) the client tracks and reports back. */
public final class PacketWatcherAllDataNotify extends BasePacket {
    private static final int WATCHER_LIST_FIELD = 12;

    public PacketWatcherAllDataNotify(Collection<Integer> watcherIds) {
        super(PacketOpcodes.WatcherAllDataNotify);

        var data = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(data);
        try {
            if (!watcherIds.isEmpty()) {
                int size = 0;
                for (int id : watcherIds) size += CodedOutputStream.computeUInt32SizeNoTag(id);
                output.writeTag(WATCHER_LIST_FIELD, com.google.protobuf.WireFormat.WIRETYPE_LENGTH_DELIMITED);
                output.writeUInt32NoTag(size);
                for (int id : watcherIds) output.writeUInt32NoTag(id);
            }
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.setData(data.toByteArray());
    }
}
