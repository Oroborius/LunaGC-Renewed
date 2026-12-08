package emu.grasscutter.server.packet.send;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.binout.ScenePointEntry;
import emu.grasscutter.data.common.PointData;
import emu.grasscutter.game.dungeons.WeeklyBossRewards;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.DungeonEntryInfoOuterClass.DungeonEntryInfo;
import emu.grasscutter.net.proto.DungeonEntryInfoRspOuterClass.DungeonEntryInfoRsp;
import emu.grasscutter.net.proto.DungeonEntryPointInfoOuterClass.DungeonEntryPointInfo;
import java.util.*;

public class PacketDungeonEntryInfoRsp extends BasePacket {

    public PacketDungeonEntryInfoRsp(PointData pointData) {
        this(pointData, List.of());
    }

    /**
     * Used in conjunction with quest-related dungeons.
     *
     * @param pointData The data associated with the dungeon.
     * @param additional A collection of additional quest-related dungeon IDs.
     */
    public PacketDungeonEntryInfoRsp(PointData pointData, List<Integer> additional) {
        this(null, pointData, additional);
    }

    public PacketDungeonEntryInfoRsp(Player player, PointData pointData) {
        this(player, pointData, List.of());
    }

    public PacketDungeonEntryInfoRsp(Player player, PointData pointData, List<Integer> additional) {
        super(PacketOpcodes.DungeonEntryInfoRsp);

        var entries = buildEntries(player, pointData, additional);
        this.setData(DungeonEntryInfoRsp.newBuilder()
                .setPointId(pointData.getId())
                .setRecommendDungeonId(recommendDungeon(player, entries))
                .addAllDungeonEntryList(entries));
    }

    public PacketDungeonEntryInfoRsp(Player player, List<ScenePointEntry> points) {
        super(PacketOpcodes.DungeonEntryInfoRsp);

        var packet = DungeonEntryInfoRsp.newBuilder();
        for (var point : points) {
            var entries = buildEntries(
                    player, point.getPointData(), player.getQuestManager().questsForDungeon(point));
            packet.addDungeonEntryPointList(DungeonEntryPointInfo.newBuilder()
                    .setSceneId(point.getSceneId())
                    .setPointId(point.getPointData().getId())
                    .setRecommendDungeonId(recommendDungeon(player, entries))
                    .addAllDungeonEntryList(entries));
        }
        this.setData(packet);
    }

    private static List<DungeonEntryInfo> buildEntries(
            Player player, PointData pointData, List<Integer> additional) {
        var dungeonIds = new LinkedHashSet<Integer>();
        if (pointData.getDungeonIds() != null) {
            for (int id : pointData.getDungeonIds()) {
                dungeonIds.add(id);
            }
        }
        dungeonIds.addAll(additional);

        var entries = new ArrayList<DungeonEntryInfo>(dungeonIds.size());
        for (int id : dungeonIds) {
            var entry = DungeonEntryInfo.newBuilder().setDungeonId(id);
            // Ported from AstaPS (MeChen618/AstaPS, GPL-3.0), commit f0cbdb25: weekly boss price.
            var weekly = player == null ? null : WeeklyBossRewards.asWeekly(GameData.getDungeonDataMap().get(id));
            if (weekly != null) {
                entry.setWeeklyBossResinDiscountInfo(WeeklyBossRewards.discountInfo(player, weekly));
            }
            entries.add(entry.build());
        }
        return entries;
    }

    private static int recommendDungeon(Player player, List<DungeonEntryInfo> entries) {
        if (player == null) return 0;

        int recommended = 0;
        int bestRank = -1;
        for (var entry : entries) {
            var dungeon = GameData.getDungeonDataMap().get(entry.getDungeonId());
            if (dungeon == null) continue;
            int rank = dungeon.getLimitLevel();
            if (rank <= player.getLevel() && rank > bestRank) {
                recommended = entry.getDungeonId();
                bestRank = rank;
            }
        }
        return recommended;
    }

    public PacketDungeonEntryInfoRsp() {
        super(PacketOpcodes.DungeonEntryInfoRsp);

        DungeonEntryInfoRsp proto = DungeonEntryInfoRsp.newBuilder().setRetcode(1).build();

        this.setData(proto);
    }
}
