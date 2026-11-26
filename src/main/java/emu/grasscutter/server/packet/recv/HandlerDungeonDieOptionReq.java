package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.DungeonDieOptionReqOuterClass.DungeonDieOptionReq;
import emu.grasscutter.net.proto.PlayerDieOptionOuterClass.PlayerDieOption;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.DungeonDieOptionReq)
public class HandlerDungeonDieOptionReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        DungeonDieOptionReq req = DungeonDieOptionReq.parseFrom(payload);
        var player = session.getPlayer();
        var dungeons = player.getServer().getDungeonSystem();
        var option = req.getDieOption();
        if (req.getIsQuitImmediately() || option == PlayerDieOption.DIE_OPT_CANCEL) {
            dungeons.exitDungeon(player);
        } else if (option == PlayerDieOption.DIE_OPT_REPLAY) {
            dungeons.restartDungeon(player);
        }
        var response = new BasePacket(PacketOpcodes.DungeonDieOptionRsp);
        if (header != null && header.length > 0) response.setHeader(header);
        session.send(response);
    }
}
