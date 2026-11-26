package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.data.GameData;
import emu.grasscutter.game.theater.TheaterLobby;
import emu.grasscutter.game.theater.TheaterSeason;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketRoleCombatSeasonInfoNotify;
import java.io.ByteArrayOutputStream;

@Opcodes(PacketOpcodes.RoleCombatEnterLobbyReq)
public final class HandlerRoleCombatEnterLobbyReq extends PacketHandler {
    private static final int LIBRARY_SCENE = 1004;
    private static final int THEATER_ENTRANCE = 2;
    private static final int THEATER_UNLOCK = 4700;
    private static final int THEATER_INTRO_QUEST = 70676;

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var player = session.getPlayer();
        var scene = player.getScene();
        var entrance = GameData.getScenePointEntryById(LIBRARY_SCENE, THEATER_ENTRANCE);
        var intro = player.getQuestManager().getMainQuestById(THEATER_INTRO_QUEST);
        boolean available = player.getProgressManager().getOpenState(THEATER_UNLOCK) > 0
                || (intro != null && !intro.isFinished());
        boolean canEnter = scene != null && scene.getId() == LIBRARY_SCENE
                && !player.getWorld().isMultiplayer()
                && available
                && entrance != null
                && player.getPosition().computeDistance(entrance.getPointData().getPos()) < 8;
        var performance = session.getTheaterPerformance();
        boolean returned = performance != null && performance.leaveAct(player);
        boolean entered = returned || (canEnter && session.getServer().getDungeonSystem()
                .enterDungeon(player, THEATER_ENTRANCE, TheaterLobby.DUNGEON_ID, true));

        var response = new BasePacket(PacketOpcodes.RoleCombatEnterLobbyRsp);
        if (!entered) {
            var bytes = new ByteArrayOutputStream();
            var out = CodedOutputStream.newInstance(bytes);
            out.writeInt32(6, Retcode.RET_DUNGEON_ENTER_FAIL.getNumber());
            out.flush();
            response.setData(bytes.toByteArray());
        }
        session.send(response);
        if (entered) {
            TheaterLobby.ensureFantasiaTome(player.getScene());
            TheaterSeason.current().ifPresent(
                    season -> session.send(new PacketRoleCombatSeasonInfoNotify(season)));
        }
    }
}
