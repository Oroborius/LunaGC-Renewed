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
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.EntityMonster;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.packet.WireRemap;
import emu.grasscutter.scripts.data.SceneGroup;
import emu.grasscutter.utils.Utils;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

final class TheaterBattle implements DungeonSettleListener {
    private static final int DUNGEON_ID = 149;
    private static final int BATTLE_GROUP = 248001001;
    private static final int TEAM_EDITOR = 70350507;
    private static final int TEAM_EDITOR_CONFIG = 1028;
    private static final int RESULTS_RETURN_SECONDS = 45;
    private static final int FINAL_RESULTS_REVEAL_SECONDS = 8;

    private final Player player;
    private final TheaterAct act;
    private final TheaterAct.Stage stage;
    private final int lobbyPreviousScene;
    private final int lobbyPreviousPoint;
    private Scene scene;
    private EntityGadget teamEditor;
    private int startedAt;
    private boolean started;
    private boolean settled;
    private boolean cleared;
    private final TheaterPerformance performance;

    TheaterBattle(Player player, TheaterAct act, TheaterAct.Stage stage, TheaterPerformance performance) {
        this.player = player;
        this.act = act;
        this.stage = stage;
        this.performance = performance;
        var lobby = player.getScene();
        this.lobbyPreviousScene = lobby.getPrevScene();
        this.lobbyPreviousPoint = lobby.getPrevScenePoint();
    }

    boolean enter() {
        if (!player.getServer().getDungeonSystem().enterDungeon(player, 1, DUNGEON_ID, true, this)) {
            return false;
        }
        scene = player.getScene();
        Grasscutter.getLogger().info("Theater Act {}: player {} entered stage {} in dungeon {}",
                act.actNumber(), player.getUid(), stage.id(), DUNGEON_ID);
        return true;
    }

    void onSceneReady() {
        if (!isInBattleScene() || teamEditor != null || started
                || !GameData.getGadgetDataMap().containsKey(TEAM_EDITOR)) {
            return;
        }
        teamEditor = new EntityGadget(scene, TEAM_EDITOR,
                new Position(0.004f, 57.358f, 0.044f), new Position(0, 180, 0));
        teamEditor.setBlockId(scene.getId());
        teamEditor.setGroupId(BATTLE_GROUP);
        teamEditor.setConfigId(TEAM_EDITOR_CONFIG);
        scene.addEntity(teamEditor);
    }

    boolean canStart() {
        return teamEditor != null && !started;
    }

    void startCombat() {
        started = true;
        startedAt = scene.getSceneTimeSeconds();
        scene.removeEntity(teamEditor);
        teamEditor = null;
        Grasscutter.getLogger().info("Theater Act {}: player {} started stage {} with party {}",
                act.actNumber(), player.getUid(), stage.id(),
                player.getTeamManager().getActiveTeam().stream()
                        .map(member -> member.getAvatar().getAvatarId()).toList());

        if (scene.getChallenge() != null || scene.getScriptManager().getConfig() != null) {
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

    boolean cleared() {
        return cleared;
    }

    boolean settled() {
        return settled;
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
        if (!started || settled || !isInBattleScene() || reason == BaseDungeonResult.DungeonEndReason.QUIT) {
            return;
        }
        settled = true;
        var stats = new DungeonEndStats(
                scene.getKilledMonsterCount(),
                Math.max(0, scene.getSceneTimeSeconds() - startedAt),
                0, reason);
        cleared = reason.isSuccess();
        var members = player.getTeamManager().getActiveTeam();
        int battleDuration = Math.max(1, stats.getTimeTaken());
        var recruits = cleared
                ? performance.completeAct(
                        members.stream().map(member -> member.getAvatar().getAvatarId()).toList(), battleDuration)
                : List.<Long>of();
        var result = new BaseDungeonResult(manager.getDungeonData(), stats);
        int now = Utils.getCurrentSeconds();
        int closeTime = Math.clamp(result.getCloseTime(), now + 1, now + RESULTS_RETURN_SECONDS);
        try {
            var bytes = new ByteArrayOutputStream();
            bytes.write(WireRemap.outgoing(PacketOpcodes.DungeonSettleNotify,
                    result.getProto().setCloseTime(closeTime).build().toByteArray()));
            var details = new ByteArrayOutputStream();
            var out = CodedOutputStream.newInstance(details);
            if (cleared) {
                out.writeUInt32(4, stage.flowers());
            }
            var star = stage.starTarget();
            if (star.isPresent()) {
                var target = new ByteArrayOutputStream();
                var objective = CodedOutputStream.newInstance(target);
                objective.writeUInt32(4, star.get().getId());
                objective.writeBool(10, cleared && star.get().isMet(stats.getTimeTaken()));
                objective.writeBool(11, true);
                objective.flush();
                out.writeByteArray(6, target.toByteArray());
            }
            boolean finalClear = cleared && act.actNumber() == act.actCount();
            if (finalClear) {
                out.writeBool(1, true);
                out.writeByteArray(3, performance.encodeFinalResults());
                out.writeUInt32(10, closeTime);
            }
            out.writeUInt32(7, act.difficultyId());
            for (long guid : recruits) {
                out.writeUInt64(15, guid);
            }
            out.writeUInt32(11, battleDuration);
            for (var member : members) {
                out.writeUInt64(14, member.getAvatar().getGuid());
            }
            out.flush();
            var packet = new BasePacket(PacketOpcodes.DungeonSettleNotify);
            var settle = CodedOutputStream.newInstance(bytes);
            settle.writeByteArray(373, details.toByteArray());
            settle.flush();
            packet.setData(bytes.toByteArray());
            if (!recruits.isEmpty()) {
                player.sendPacket(performance.board());
            }
            player.sendPacket(packet);
            var scheduler = player.getServer().getScheduler();
            if (finalClear) {
                scheduler.scheduleDelayedTask(() -> {
                    try {
                        performance.showFinalResults(player);
                    } catch (IOException e) {
                        Grasscutter.getLogger().warn(
                                "Could not show Theater results for player {}", player.getUid(), e);
                    }
                }, FINAL_RESULTS_REVEAL_SECONDS);
            }
            scheduler.scheduleDelayedTask(() -> {
                try {
                    performance.leaveAfterResults(player, this);
                } catch (IOException e) {
                    Grasscutter.getLogger().warn("Could not leave Theater results for player {}", player.getUid(), e);
                }
            }, closeTime - now);
            Grasscutter.getLogger().info("Theater Act {}: player {} settled stage {} with {}, {} Flowers, {}s",
                    act.actNumber(), player.getUid(), stage.id(), reason,
                    cleared ? stage.flowers() : 0, stats.getTimeTaken());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
