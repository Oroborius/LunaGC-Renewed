package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;
import emu.grasscutter.game.achievement.AchievementWatchers;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;
import java.util.ArrayList;

/** The client reports a watcher trigger by type and parameters. */
@Opcodes(PacketOpcodes.WatcherEventTypeNotify)
public final class HandlerWatcherEventTypeNotify extends PacketHandler {
    private static final int TRIGGER_TYPE_FIELD = 1;
    private static final int PARAM_LIST_FIELD = 6;
    private static final int ADD_PROGRESS_FIELD = 15;

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var input = CodedInputStream.newInstance(payload);
        int triggerType = 0;
        int addProgress = 0;
        var params = new ArrayList<Integer>();
        int tag;
        while ((tag = input.readTag()) != 0) {
            int field = tag >>> 3;
            if (field == TRIGGER_TYPE_FIELD) {
                triggerType = input.readUInt32();
            } else if (field == ADD_PROGRESS_FIELD) {
                addProgress = input.readUInt32();
            } else if (field == PARAM_LIST_FIELD) {
                if (WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                    int limit = input.pushLimit(input.readRawVarint32());
                    while (input.getBytesUntilLimit() > 0) params.add(input.readUInt32());
                    input.popLimit(limit);
                } else {
                    params.add(input.readUInt32());
                }
            } else if (!input.skipField(tag)) {
                return;
            }
        }
        AchievementWatchers.onTypeEvent(session.getPlayer(), triggerType, params, addProgress);
    }
}
