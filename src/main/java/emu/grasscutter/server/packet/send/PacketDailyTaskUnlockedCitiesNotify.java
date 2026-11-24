package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;

public final class PacketDailyTaskUnlockedCitiesNotify extends BasePacket {
    private static final int CITY_IDS_FIELD = 1;

    public PacketDailyTaskUnlockedCitiesNotify(List<Integer> cities) {
        super(PacketOpcodes.DailyTaskUnlockedCitiesNotify);

        var data = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(data);
        try {
            for (int city : cities) {
                output.writeUInt32(CITY_IDS_FIELD, city);
            }
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.setData(data.toByteArray());
    }
}
