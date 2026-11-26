package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.GameConstants;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;

@Opcodes(PacketOpcodes._GetBeyondPlayerInfoReq)
public class HandlerGetBeyondPlayerInfoReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws IOException {
        var input = CodedInputStream.newInstance(payload);
        Set<Integer> uids = new LinkedHashSet<>();
        int context = 0;
        while (!input.isAtEnd()) {
            int tag = input.readTag();
            switch (tag) {
                case 64 -> context = input.readUInt32();
                case 112 -> uids.add(input.readUInt32());
                case 114 -> {
                    int size = input.readRawVarint32();
                    int previousLimit = input.pushLimit(size);
                    while (!input.isAtEnd()) {
                        uids.add(input.readUInt32());
                    }
                    input.popLimit(previousLimit);
                }
                default -> input.skipField(tag);
            }
        }

        var bytes = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(bytes);
        for (int uid : uids) {
            boolean isServerFriend = uid == GameConstants.SERVER_CONSOLE_UID;
            var player = session.getServer().getPlayerByUid(uid);
            if (!isServerFriend && player == null
                    && !session.getPlayer().getFriendsList().isFriendsWith(uid)) {
                continue;
            }

            // Friends in Teyvat use the default world type and have no Miliastra details.
            var detailBytes = new ByteArrayOutputStream();
            var detail = CodedOutputStream.newInstance(detailBytes);
            detail.writeUInt32(1, uid);
            if (isServerFriend || (player != null && player.isOnline())) {
                detail.writeEnum(2, 1);
            }
            detail.flush();
            output.writeByteArray(9, detailBytes.toByteArray());
        }
        if (context != 0) {
            output.writeUInt32(13, context);
        }
        output.flush();

        var response = new BasePacket(PacketOpcodes._GetBeyondPlayerInfoRsp);
        response.setData(bytes.toByteArray());
        session.send(response);
    }
}
