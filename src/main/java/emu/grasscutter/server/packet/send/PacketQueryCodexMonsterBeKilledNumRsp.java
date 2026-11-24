package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * Archive "defeated / captured" counts for the requested monsters and wildlife.
 *
 * <p>The 7.0 client reads three parallel lists - the codex ids (field 2) and two per-entry count
 * lists (fields 3 and 10) - and indexes the count lists by the position of each id. Sending only
 * the id list (or skipping ids the player has not met) made the client index past the end of the
 * count lists, throw inside its packet dispatch, and leave open menus unresponsive. Every requested
 * id is therefore answered, in order, with a count (0 when unknown) in both count lists.
 */
public class PacketQueryCodexMonsterBeKilledNumRsp extends BasePacket {
    private static final int FIELD_CODEX_ID_LIST = 2;
    private static final int FIELD_COUNT_LIST_A = 3;
    private static final int FIELD_COUNT_LIST_B = 10;

    public PacketQueryCodexMonsterBeKilledNumRsp(Player player, List<Integer> codexList) {
        super(PacketOpcodes.QueryCodexMonsterBeKilledNumRsp);

        var unlocked = player.getCodex().getUnlockedAnimal();
        int[] ids = codexList.stream().mapToInt(Integer::intValue).toArray();
        IntUnaryOperator count = id -> Math.max(0, unlocked.getOrDefault(id, 0));

        try {
            var bytes = new ByteArrayOutputStream();
            var out = CodedOutputStream.newInstance(bytes);
            writePacked(out, FIELD_CODEX_ID_LIST, ids, IntUnaryOperator.identity());
            writePacked(out, FIELD_COUNT_LIST_A, ids, count);
            writePacked(out, FIELD_COUNT_LIST_B, ids, count);
            out.flush();
            this.setData(bytes.toByteArray());
        } catch (IOException e) {
            this.setData(new byte[0]);
        }
    }

    private static void writePacked(
            CodedOutputStream out, int field, int[] ids, IntUnaryOperator value) throws IOException {
        if (ids.length == 0) return;
        int size = 0;
        for (int id : ids) size += CodedOutputStream.computeUInt32SizeNoTag(value.applyAsInt(id));
        out.writeTag(field, com.google.protobuf.WireFormat.WIRETYPE_LENGTH_DELIMITED);
        out.writeUInt32NoTag(size);
        for (int id : ids) out.writeUInt32NoTag(value.applyAsInt(id));
    }
}
