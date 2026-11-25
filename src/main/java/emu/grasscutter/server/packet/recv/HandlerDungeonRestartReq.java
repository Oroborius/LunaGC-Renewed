package emu.grasscutter.server.packet.recv;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketDungeonRestartRsp;

@Opcodes(PacketOpcodes.DungeonRestartReq)
public class HandlerDungeonRestartReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var player = session.getPlayer();
        var scene = player == null ? null : player.getScene();
        var manager = scene == null ? null : scene.getDungeonManager();

        int retcode = Retcode.RET_DUNGEON_ENTER_FAIL_VALUE;
        int dungeonId = 0;
        int pointId = 0;
        try {
            if (manager != null && manager.getDungeonData() != null) {
                dungeonId = manager.getDungeonData().getId();
                pointId = scene.getPrevScenePoint();
                if (session.getServer().getDungeonSystem().restartDungeon(player)) {
                    retcode = Retcode.RET_SUCC_VALUE;
                }
            }
        } catch (Exception e) {
            Grasscutter.getLogger()
                    .warn("Domain restart failed uid={}", player == null ? 0 : player.getUid(), e);
        }

        var rsp = new PacketDungeonRestartRsp(retcode, dungeonId, pointId);
        if (header != null && header.length > 0) rsp.setHeader(header);
        session.send(rsp);
    }
}
