package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

public final class PacketAdjustWorldLevelRsp extends BasePacket {
    public PacketAdjustWorldLevelRsp(Retcode result, int worldLevel, int cooldownEndTime) {
        super(PacketOpcodes.AdjustWorldLevelRsp);

        var data = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(data);
        try {
            output.writeUInt32(3, worldLevel);
            output.writeInt32(9, result.getNumber());
            output.writeUInt32(14, cooldownEndTime);
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        setData(data.toByteArray());
    }
}
