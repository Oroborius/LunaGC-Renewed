package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.game.dungeons.enums.DungeonType;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.PlayerEnterDungeonReqOuterClass.PlayerEnterDungeonReq;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketPlayerEnterDungeonRsp;

@Opcodes(PacketOpcodes.PlayerEnterDungeonReq)
public class HandlerPlayerEnterDungeonReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req = PlayerEnterDungeonReq.parseFrom(payload);
        var player = session.getPlayer();
        var data = GameData.getDungeonDataMap().get(req.getDungeonId());
        boolean rankAllowed =
                data != null
                        && (data.getType() != DungeonType.DUNGEON_DAILY_FIGHT
                                || player.getLevel() >= data.getLimitLevel());
        boolean success = rankAllowed
                && session.getServer().getDungeonSystem()
                        .enterDungeon(player, req.getPointId(), req.getDungeonId(), true);
        player.sendPacket(new PacketPlayerEnterDungeonRsp(req.getPointId(), req.getDungeonId(), success));
    }
}
