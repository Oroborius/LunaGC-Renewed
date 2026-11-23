package emu.grasscutter.server.packet.recv;

import com.google.protobuf.CodedInputStream;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.PlayerProperty;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketAdjustWorldLevelRsp;
import emu.grasscutter.utils.Utils;

@Opcodes(PacketOpcodes.AdjustWorldLevelReq)
public final class HandlerAdjustWorldLevelReq extends PacketHandler {
    private static final int MIN_WORLD_LEVEL = 3;
    private static final int COOLDOWN_SECONDS = 24 * 60 * 60;

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var input = CodedInputStream.newInstance(payload);
        int currentLevel = 0;
        int requestedLevel = 0;
        int tag;
        while ((tag = input.readTag()) != 0) {
            switch (tag) {
                case 16 -> currentLevel = input.readUInt32();
                case 80 -> requestedLevel = input.readUInt32();
                default -> {
                    if (!input.skipField(tag)) return;
                }
            }
        }

        Player player = session.getPlayer();
        synchronized (player) {
            var result = adjust(player, currentLevel, requestedLevel);
            session.send(new PacketAdjustWorldLevelRsp(
                    result, player.getWorldLevel(), player.getWorldLevelAdjustmentEndTime()));
        }
    }

    private Retcode adjust(Player player, int currentLevel, int requestedLevel) {
        if (player.getWorld() == null || player.getWorld().getHost() != player) {
            return Retcode.RET_NOT_IN_SELF_SCENE;
        }
        if (player.getWorld().isMultiplayer()) {
            return Retcode.RET_MP_IN_MP_MODE;
        }

        int limit = player.getWorldLevelLimit();
        if (limit < MIN_WORLD_LEVEL) {
            return Retcode.RET_WORLD_LEVEL_ADJUST_MIN_LEVEL;
        }
        int now = Utils.getCurrentSeconds();
        if (player.getWorldLevelAdjustmentEndTime() > now) {
            return Retcode.RET_WORLD_LEVEL_ADJUST_CD;
        }
        boolean lowering = currentLevel == limit && requestedLevel == limit - 1;
        boolean restoring = currentLevel == limit - 1 && requestedLevel == limit;
        if (currentLevel != player.getWorldLevel() || (!lowering && !restoring)
                || !player.setWorldLevel(requestedLevel)) {
            return Retcode.RET_FAIL;
        }

        player.setProperty(PlayerProperty.PROP_PLAYER_WORLD_LEVEL_ADJUST_CD, now + COOLDOWN_SECONDS);
        player.save();
        return Retcode.RET_SUCC;
    }
}
