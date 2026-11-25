package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.dungeon.DungeonEntryData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Adventurer Handbook - Domains page: the domains listed in the handbook with today's domain
 * line-up. The entry layout is written directly because it differs from the generated class.
 */
public class PacketGetDailyDungeonEntryInfoRsp extends BasePacket {
    private static final int RETCODE_FIELD = 8;
    private static final int ENTRY_LIST_FIELD = 12;

    // Handbook domain entry.
    private static final int SHOWN_FIELD = 4;
    private static final int IS_QUICK_OPEN_FIELD = 5;
    private static final int RECOMMEND_DUNGEON_ID_FIELD = 8;
    private static final int RECOMMEND_DUNGEON_INFO_FIELD = 9;
    private static final int LISTED_FIELD = 10;
    private static final int DUNGEON_ENTRY_ID_FIELD = 11;
    private static final int DUNGEON_ENTRY_CONFIG_ID_FIELD = 12;
    private static final int DUNGEON_ID_LIST_FIELD = 15;

    // Recommended domain info.
    private static final int IS_PASSED_FIELD = 8;
    private static final int DUNGEON_ID_FIELD = 15;

    public PacketGetDailyDungeonEntryInfoRsp(Integer sceneId) {
        this(null, sceneId);
    }

    public PacketGetDailyDungeonEntryInfoRsp(Player player, Integer sceneId) {
        super(PacketOpcodes.GetDailyDungeonEntryInfoRsp);
        int scene = sceneId == null || sceneId <= 0 ? 3 : sceneId;

        var data = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(data);
        try {
            for (var entry : GameData.getDungeonEntryDataMap().values()) {
                if (entry.getSceneId() != scene || !entry.isShowInAdvHandbook()) continue;
                byte[] encoded = encodeEntry(player, entry);
                if (encoded == null) continue;
                output.writeByteArray(ENTRY_LIST_FIELD, encoded);
            }
            output.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.setData(data.toByteArray());
    }

    private static byte[] encodeEntry(Player player, DungeonEntryData entry) throws IOException {
        int[] dungeonIds = resolveDungeonIds(entry);
        if (dungeonIds.length == 0) return null;

        int level = player != null ? player.getLevel() : 60;
        int recommend = pickRecommendDungeonId(dungeonIds, level);
        List<Integer> ordered = new ArrayList<>();
        ordered.add(recommend);
        for (int id : dungeonIds) if (id != recommend) ordered.add(id);

        // Quick-open only for entrances the player has discovered; "passed" only for cleared domains.
        boolean discovered =
                player != null
                        && player.getUnlockedScenePoints(entry.getSceneId()).contains(entry.getDungeonEntryId());
        boolean passed =
                player != null
                        && player.getPlayerProgress() != null
                        && player.getPlayerProgress().getCompletedDungeons().contains(recommend);

        var info = new ByteArrayOutputStream();
        var infoOut = CodedOutputStream.newInstance(info);
        if (passed) infoOut.writeBool(IS_PASSED_FIELD, true);
        infoOut.writeUInt32(DUNGEON_ID_FIELD, recommend);
        infoOut.flush();

        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        out.writeBool(SHOWN_FIELD, true);
        if (discovered) out.writeBool(IS_QUICK_OPEN_FIELD, true);
        out.writeUInt32(RECOMMEND_DUNGEON_ID_FIELD, recommend);
        out.writeByteArray(RECOMMEND_DUNGEON_INFO_FIELD, info.toByteArray());
        out.writeBool(LISTED_FIELD, true);
        out.writeUInt32(DUNGEON_ENTRY_ID_FIELD, entry.getDungeonEntryId());
        out.writeUInt32(DUNGEON_ENTRY_CONFIG_ID_FIELD, entry.getId());
        int size = 0;
        for (int id : ordered) size += CodedOutputStream.computeUInt32SizeNoTag(id);
        out.writeTag(DUNGEON_ID_LIST_FIELD, com.google.protobuf.WireFormat.WIRETYPE_LENGTH_DELIMITED);
        out.writeUInt32NoTag(size);
        for (int id : ordered) out.writeUInt32NoTag(id);
        out.flush();
        return bytes.toByteArray();
    }

    private static int pickRecommendDungeonId(int[] dungeonIds, int playerLevel) {
        int bestId = dungeonIds[dungeonIds.length - 1];
        int bestLimit = -1;
        for (int id : dungeonIds) {
            var dungeon = GameData.getDungeonDataMap().get(id);
            int limit = dungeon != null ? dungeon.getLimitLevel() : 0;
            if (limit <= playerLevel && limit >= bestLimit) {
                bestLimit = limit;
                bestId = id;
            }
        }
        return bestId;
    }

    /** Today's domains for rotating entrances, otherwise the entrance's fixed domains. */
    private static int[] resolveDungeonIds(DungeonEntryData entry) {
        var point = GameData.getScenePointEntryById(entry.getSceneId(), entry.getDungeonEntryId());
        if (point == null || point.getPointData() == null) return new int[0];
        var pointData = point.getPointData();
        if (pointData.getDungeonRandomList() != null && pointData.getDungeonRandomList().length > 0) {
            pointData.updateDailyDungeon();
        }
        int[] ids = pointData.getDungeonIds();
        if (ids != null && ids.length > 0) return Arrays.copyOf(ids, ids.length);
        return pointData.getDungeonRandomList() != null ? pointData.getDungeonRandomList() : new int[0];
    }
}
