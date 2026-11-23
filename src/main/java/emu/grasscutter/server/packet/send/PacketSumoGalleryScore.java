package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

public final class PacketSumoGalleryScore extends BasePacket {
    public PacketSumoGalleryScore(int score) {
        super(PacketOpcodes.GallerySumoKillMonsterNotify);

        var data = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(data);
        try {
            output.writeUInt32(10, score);
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        setData(data.toByteArray());
    }
}
