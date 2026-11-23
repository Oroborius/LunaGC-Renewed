package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

public final class PacketWindFieldGallery {
    private PacketWindFieldGallery() {}

    public static BasePacket score(int showId, int startedAt, int duration, int currentBallCount,
            int maxBallCount, int windCount, int coinCount, int defeatedMonsters) {
        var data = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(data);
        try {
            output.writeUInt32(1, windCount);
            output.writeUInt32(5, maxBallCount);
            output.writeUInt32(6, coinCount);
            output.writeUInt32(7, duration);
            output.writeUInt32(8, currentBallCount);
            output.writeUInt32(13, startedAt);
            output.writeUInt32(14, showId);
            output.writeUInt32(15, defeatedMonsters);
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        var packet = new BasePacket(PacketOpcodes.WindFieldGalleryInfoNotify);
        packet.setData(data.toByteArray());
        return packet;
    }

    public static BasePacket challenge(int showId, int startedAt, int duration, int currentBallCount,
            int maxBallCount, boolean started, boolean succeeded) {
        var data = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(data);
        try {
            output.writeUInt32(1, currentBallCount);
            output.writeBool(6, started);
            output.writeUInt32(7, startedAt);
            output.writeBool(8, succeeded);
            output.writeUInt32(9, showId);
            output.writeUInt32(11, duration);
            output.writeUInt32(13, maxBallCount);
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        var packet = new BasePacket(PacketOpcodes.WindFieldGalleryChallengeInfoNotify);
        packet.setData(data.toByteArray());
        return packet;
    }
}
