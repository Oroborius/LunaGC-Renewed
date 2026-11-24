package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.AvatarExpeditionStartReqOuterClass.AvatarExpeditionStartReq;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketAvatarExpeditionStartRsp;
import emu.grasscutter.utils.Utils;
import emu.grasscutter.net.proto._AvatarExpeditionBasicInfoOuterClass._AvatarExpeditionBasicInfo;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import java.util.ArrayList;
import java.util.List;

@Opcodes(PacketOpcodes.AvatarExpeditionStartReq)
public class HandlerAvatarExpeditionStartReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        AvatarExpeditionStartReq req = AvatarExpeditionStartReq.parseFrom(payload);
        var player = session.getPlayer();

        // 7.0 sends a list of expeditions in one request instead of a single flattened one.
        var unlocked = session.getServer().getExpeditionSystem().getUnlockedRoutes(player);
        if (req.getBasicInfoListList().stream().anyMatch(info -> !unlocked.contains(info.getExpId()))) {
            session.send(new PacketAvatarExpeditionStartRsp(
                    player.getExpeditionInfo(), List.of(), Retcode.RET_POINT_NOT_UNLOCKED));
            return;
        }
        int startTime = Utils.getCurrentSeconds();
        var started = new ArrayList<_AvatarExpeditionBasicInfo>();
        for (var info : req.getBasicInfoListList()) {
            var assignment = player.addExpeditionInfo(
                    info.getAvatarGuid(), info.getExpId(), info.getHourTime(), startTime);
            started.add(info.toBuilder().setShortenRatio(assignment.getShortenRatio()).build());
        }
        player.save();
        session.send(
                new PacketAvatarExpeditionStartRsp(
                        player.getExpeditionInfo(), started));
    }
}