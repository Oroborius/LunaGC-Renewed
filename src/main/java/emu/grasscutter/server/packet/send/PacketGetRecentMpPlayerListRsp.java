package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

public class PacketGetRecentMpPlayerListRsp extends BasePacket {
    public PacketGetRecentMpPlayerListRsp(Player player) throws IOException {
        super(PacketOpcodes.GetRecentMpPlayerListRsp);

        var bytes = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(bytes);
        for (int uid : player.getRecentCoopPlayerIds()) {
            var peer = player.getServer().getPlayerByUid(uid, true);
            if (peer != null) {
                output.writeByteArray(10, peer.getProfile().toFriendBrief().toByteArray());
            }
        }
        output.flush();
        setData(bytes.toByteArray());
    }
}
