package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.game.theater.TheaterSeason;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

public final class PacketRoleCombatSeasonInfoNotify extends BasePacket {
    private static final int SEASON_INFO = 12;
    private static final int SEASON_BEGIN_TIME = 41;
    private static final int SEASON_END_TIME = 14;
    private static final int SEASON_ID = 6;
    private static final int CURRENT_SCHEDULE_ID = 8;

    public PacketRoleCombatSeasonInfoNotify(TheaterSeason season) {
        super(PacketOpcodes.RoleCombatSeasonInfoNotify);
        try {
            var bytes = new ByteArrayOutputStream();
            var out = CodedOutputStream.newInstance(bytes);
            out.writeByteArray(SEASON_INFO, encodeSeason(season));
            out.flush();
            setData(bytes.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] encodeSeason(TheaterSeason season) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        out.writeUInt32(SEASON_BEGIN_TIME, season.beginTimestamp());
        out.writeUInt32(SEASON_END_TIME, season.endTimestamp());
        out.writeUInt32(SEASON_ID, season.schedule().getScheduleId());
        out.writeUInt32(CURRENT_SCHEDULE_ID, season.schedule().getScheduleId());
        out.writeUInt32(13, season.schedule().getScheduleId());
        out.flush();
        return bytes.toByteArray();
    }
}
