package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import emu.grasscutter.game.achievement.AchievementWatchers;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.server.game.GameSession;

/** The client reports progress on one watcher it was told to track. */
@Opcodes(PacketOpcodes.WatcherEventNotify)
public final class HandlerWatcherEventNotify extends PacketHandler {
    private static final int WATCHER_ID_FIELD = 1;
    private static final int ADD_PROGRESS_FIELD = 12;

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var input = CodedInputStream.newInstance(payload);
        int watcherId = 0;
        int addProgress = 0;
        int tag;
        while ((tag = input.readTag()) != 0) {
            switch (tag >>> 3) {
                case WATCHER_ID_FIELD -> watcherId = input.readUInt32();
                case ADD_PROGRESS_FIELD -> addProgress = input.readUInt32();
                default -> {
                    if (!input.skipField(tag)) return;
                }
            }
        }
        AchievementWatchers.onWatcherEvent(session.getPlayer(), watcherId, addProgress);
    }
}
