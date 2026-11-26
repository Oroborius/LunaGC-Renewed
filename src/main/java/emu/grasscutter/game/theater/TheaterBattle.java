package emu.grasscutter.game.theater;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.game.dungeons.DungeonEndStats;
import emu.grasscutter.game.dungeons.DungeonManager;
import emu.grasscutter.game.dungeons.DungeonSettleListener;
import emu.grasscutter.game.dungeons.challenge.WorldChallenge;
import emu.grasscutter.game.dungeons.challenge.trigger.KillMonsterCountTrigger;
import emu.grasscutter.game.dungeons.dungeon_results.BaseDungeonResult;
import emu.grasscutter.game.entity.EntityMonster;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.packet.WireRemap;
import emu.grasscutter.scripts.data.SceneGroup;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

final class TheaterBattle implements DungeonSettleListener {
    private static final int DUNGEON_ID = 149;
    private static final int BATTLE_GROUP = 248001001;

    private final Player player;
    private final TheaterAct act;
    private final TheaterAct.Stage stage;
    private final int lobbyPreviousScene;
    private final int lobbyPreviousPoint;
    private Scene scene;
    private boolean settled;

    TheaterBattle(Player player, TheaterAct act, TheaterAct.Stage stage) {
        this.player = player;
        this.act = act;
        this.stage = stage;
        var lobby = player.getScene();
        this.lobbyPreviousScene = lobby.getPrevScene();
        this.lobbyPreviousPoint = lobby.getPrevScenePoint();
    }

    boolean enter() {
        if (!player.getServer().getDungeonSystem().enterDungeon(player, 1, DUNGEON_ID, true, this)) {
            return false;
        }
        scene = player.getScene();
        Grasscutter.getLogger().info("Theater Act 1: player {} entered stage {} in dungeon {}",
                player.getUid(), stage.id(), DUNGEON_ID);
        return true;
    }

    void onSceneReady() {
        if (scene != player.getScene() || scene.getChallenge() != null
                || scene.getScriptManager().getConfig() != null) {
            return;
        }
        var monsters = TheaterAct.monsterIds(stage);
        if (monsters.isEmpty()) {
            return;
        }
        var group = SceneGroup.of(BATTLE_GROUP);
        int index = 0;
        for (int id : monsters) {
            var data = GameData.getMonsterDataMap().get(id);
            var position = new Position((index++ - (monsters.size() - 1) / 2f) * 3f, 56.703f, 0);
            var monster = new EntityMonster(scene, data, position, new Position(), act.monsterLevel());
            monster.setGroupId(group.id);
            scene.addEntity(monster);
        }
        var challenge = new WorldChallenge(scene, group, 1, 1,
                List.of(monsters.size(), group.id), 0, monsters.size(), List.of(new KillMonsterCountTrigger()));
        scene.setChallenge(challenge);
        challenge.start();
    }

    boolean isInBattleScene() {
        return scene != null && scene == player.getScene();
    }

    boolean leave() {
        var dungeons = player.getServer().getDungeonSystem();
        if (!dungeons.enterDungeon(player, lobbyPreviousPoint, TheaterLobby.DUNGEON_ID, false)) {
            return false;
        }
        var lobby = player.getScene();
        lobby.setPrevScene(lobbyPreviousScene);
        lobby.setPrevScenePoint(lobbyPreviousPoint);
        TheaterLobby.ensureFantasiaTome(lobby);
        return true;
    }

    @Override
    public void onDungeonSettle(DungeonManager manager, BaseDungeonResult.DungeonEndReason reason) {
        if (settled || player.getScene() != scene || reason == BaseDungeonResult.DungeonEndReason.QUIT) {
            return;
        }
        settled = true;
        var stats = new DungeonEndStats(
                scene.getKilledMonsterCount(),
                Math.max(0, scene.getSceneTimeSeconds() - manager.getStartSceneTime()),
                0, reason);
        var result = new BaseDungeonResult(manager.getDungeonData(), stats);
        try {
            var bytes = new ByteArrayOutputStream();
            bytes.write(WireRemap.outgoing(PacketOpcodes.DungeonSettleNotify,
                    result.getProto().build().toByteArray()));
            var details = new ByteArrayOutputStream();
            var out = CodedOutputStream.newInstance(details);
            if (reason.isSuccess()) {
                out.writeUInt32(4, TheaterAct.FIRST_ACT_FLOWERS);
                out.writeUInt32(10, TheaterAct.FIRST_ACT);
            }
            out.writeUInt32(7, act.difficultyId());
            out.writeUInt32(11, Math.max(1, stats.getTimeTaken()));
            for (var member : player.getTeamManager().getActiveTeam()) {
                out.writeUInt64(14, member.getAvatar().getGuid());
            }
            out.flush();
            var packet = new BasePacket(PacketOpcodes.DungeonSettleNotify);
            var settle = CodedOutputStream.newInstance(bytes);
            settle.writeByteArray(373, details.toByteArray());
            settle.flush();
            packet.setData(bytes.toByteArray());
            player.sendPacket(packet);
            Grasscutter.getLogger().info("Theater Act 1: player {} settled stage {} with {}",
                    player.getUid(), stage.id(), reason);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
