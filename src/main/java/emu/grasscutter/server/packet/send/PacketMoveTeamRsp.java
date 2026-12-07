package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;

/** Answer to the party setup "move team" request (7.0 has no generated class for it). */
public final class PacketMoveTeamRsp extends BasePacket {
    public PacketMoveTeamRsp(Retcode result, int fromTeamId, int toTeamId) {
        super(PacketOpcodes._MoveTeamRsp);

        var data = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(data);
        try {
            if (fromTeamId != 0) output.writeUInt32(1, fromTeamId);
            if (toTeamId != 0) output.writeUInt32(11, toTeamId);
            if (result != Retcode.RET_SUCC) output.writeInt32(13, result.getNumber());
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        setData(data.toByteArray());
    }
}
