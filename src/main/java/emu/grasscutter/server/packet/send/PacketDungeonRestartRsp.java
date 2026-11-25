package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Reply to a domain restart. 7.0 layout: retcode = 7, point_id = 9, dungeon_id = 10. */
public class PacketDungeonRestartRsp extends BasePacket {
    public PacketDungeonRestartRsp(int retcode, int dungeonId, int pointId) {
        super(PacketOpcodes.DungeonRestartRsp);
        try {
            var bytes = new ByteArrayOutputStream();
            var out = CodedOutputStream.newInstance(bytes);
            if (retcode != 0) out.writeInt32(7, retcode);
            if (pointId != 0) out.writeUInt32(9, pointId);
            if (dungeonId != 0) out.writeUInt32(10, dungeonId);
            out.flush();
            this.setData(bytes.toByteArray());
        } catch (IOException e) {
            this.setData(new byte[0]);
        }
    }
}
