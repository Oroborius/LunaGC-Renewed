package emu.grasscutter.game.dungeons;

import emu.grasscutter.game.dungeons.dungeon_results.BaseDungeonResult;
import emu.grasscutter.game.dungeons.dungeon_results.BaseDungeonResult.DungeonEndReason;
import emu.grasscutter.game.dungeons.dungeon_results.TowerResult;
import emu.grasscutter.net.proto.ItemParamOuterClass.ItemParam;
import emu.grasscutter.server.packet.send.*;
import java.util.List;

public class TowerDungeonSettleListener implements DungeonSettleListener {

    @Override
    public void onDungeonSettle(DungeonManager dungeonManager, DungeonEndReason endReason) {
        var scene = dungeonManager.getScene();

        var dungeonData = dungeonManager.getDungeonData();
        if (scene.getLoadedGroups().stream()
                .anyMatch(
                        g -> {
                            var variables = scene.getScriptManager().getVariables(g.id);
                            return variables != null
                                    && variables.containsKey("stage")
                                    && variables.get("stage") == 1;
                        })) {
            return;
        }

        var players = scene.getPlayers();
        if (players.isEmpty()) {
            // Settle can land after the last player has left the scene; there is no record to
            // update and nobody to broadcast to.
            return;
        }
        var towerManager = players.get(0).getTowerManager();
        var stars = towerManager.getCurLevelStars();

        List<ItemParam> rewards = List.of();
        if (endReason == DungeonEndReason.COMPLETED && !towerManager.canContinueSelectedFloor()) {
            endReason = DungeonEndReason.FAILED;
        }
        if (endReason == DungeonEndReason.COMPLETED) {
            rewards = towerManager.grantChamberReward();
            // Update star record only when challenge completes successfully.
            towerManager.notifyCurLevelRecordChangeWhenDone(stars);
            scene.broadcastPacket(
                    new PacketTowerFloorRecordChangeNotify(
                            towerManager.getRecordMap().get(towerManager.getCurrentFloorId()),
                            towerManager.canEnterScheduleFloor()));
        }

        var challenge = scene.getChallenge();
        var finishedTime = challenge != null ? challenge.getFinishedTime() : 0;
        var dungeonStats =
                new DungeonEndStats(scene.getKilledMonsterCount(), finishedTime, 0, endReason);
        var result =
                endReason == DungeonEndReason.COMPLETED
                        ? new TowerResult(dungeonData, dungeonStats, towerManager, challenge, stars, rewards)
                        : new BaseDungeonResult(dungeonData, dungeonStats);

        scene.broadcastPacket(new PacketDungeonSettleNotify(result));
    }
}
