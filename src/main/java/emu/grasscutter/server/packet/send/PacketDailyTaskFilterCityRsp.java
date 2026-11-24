package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

public final class PacketDailyTaskFilterCityRsp extends BasePacket {
    public PacketDailyTaskFilterCityRsp(Retcode result, int cityId) {
        super(PacketOpcodes.DailyTaskFilterCityRsp);

        var data = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(data);
        try {
            output.writeInt32(1, result.getNumber());
            output.writeUInt32(8, cityId);
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.setData(data.toByteArray());
    }
}
