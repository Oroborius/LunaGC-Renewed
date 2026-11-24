package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketDailyTaskFilterCityRsp;

@Opcodes(PacketOpcodes.DailyTaskFilterCityReq)
public final class HandlerDailyTaskFilterCityReq extends PacketHandler {
    private static final int CITY_ID_TAG = (7 << 3) | WireFormat.WIRETYPE_VARINT;

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var input = CodedInputStream.newInstance(payload);
        int cityId = 0;
        int tag;
        while ((tag = input.readTag()) != 0) {
            if (tag == CITY_ID_TAG) {
                cityId = input.readUInt32();
            } else if (!input.skipField(tag)) {
                break;
            }
        }

        var player = session.getPlayer();
        player.loadDailyTaskManager();
        var manager = player.getDailyTaskManager();
        var result = manager.setPreferredCity(cityId) ? Retcode.RET_SUCC : Retcode.RET_FAIL;
        session.send(new PacketDailyTaskFilterCityRsp(result, manager.getCityId()));
    }
}
