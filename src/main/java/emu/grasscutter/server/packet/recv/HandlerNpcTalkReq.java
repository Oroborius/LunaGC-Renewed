package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.NpcTalkReqOuterClass.NpcTalkReq;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketNpcTalkRsp;

@Opcodes(PacketOpcodes.NpcTalkReq)
public class HandlerNpcTalkReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req = NpcTalkReq.parseFrom(payload);

        var player = session.getPlayer();
        var talk = GameData.getTalkConfigDataMap().get(req.getTalkId());
        if (talk != null && talk.getQuestId() == 0 && talk.getNpcId() != null
                && talk.getNpcId().contains(1512)
                && !player.getProgressManager().hasCompletedGuildIntroduction()) {
            session.send(new PacketNpcTalkRsp(req.getNpcEntityId(), req.getTalkId(), req.getEntityId(),
                    Retcode.RET_OPEN_STATE_NOT_OPEN));
            return;
        }
        player.getTalkManager().triggerTalkAction(req.getTalkId(), req.getEntityId());
        session.send(new PacketNpcTalkRsp(req.getNpcEntityId(), req.getTalkId(), req.getEntityId()));
    }
}
