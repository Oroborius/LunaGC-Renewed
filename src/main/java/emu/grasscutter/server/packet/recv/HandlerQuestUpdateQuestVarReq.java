package emu.grasscutter.server.packet.recv;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.QuestUpdateQuestVarReqOuterClass.QuestUpdateQuestVarReq;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketQuestUpdateQuestVarRsp;

@Opcodes(PacketOpcodes.QuestUpdateQuestVarReq)
public class HandlerQuestUpdateQuestVarReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        // Client sends packets. One with the value, and one with the index and the new value to
        // set/inc/dec
        var req = QuestUpdateQuestVarReq.parseFrom(payload);
        var questManager = session.getPlayer().getQuestManager();
        var subQuest = questManager.getQuestById(req.getQuestId());
        var mainQuest = questManager.getMainQuestById(req.getParentQuestId());
        if (mainQuest == null && subQuest != null) {
            mainQuest = subQuest.getMainQuest();
        }

        if (mainQuest == null) {
            session.send(new PacketQuestUpdateQuestVarRsp(req, Retcode.RET_QUEST_NOT_EXIST));
            Grasscutter.getLogger()
                    .debug(
                            "trying to update QuestVar for non existing quest s{} m{}",
                            req.getQuestId(),
                            req.getParentQuestId());
            return;
        }

        // SB-45: the 7.0 client sends its quest-variable changes as repeated field 10, each entry
        // {14: index (uint32), 12: value (int32), 8: is_add (bool)}. The generated proto has no such
        // field, so they were never applied and quests that wait on quest variables stalled.
        var in = com.google.protobuf.CodedInputStream.newInstance(payload);
        while (!in.isAtEnd()) {
            int tag = in.readTag();
            if (tag != ((10 << 3) | 2)) {
                in.skipField(tag);
                continue;
            }
            var op = in.readBytes().newCodedInput();
            int index = 0, value = 0;
            boolean isAdd = false;
            while (!op.isAtEnd()) {
                int t = op.readTag();
                if (t == (14 << 3)) index = op.readUInt32();
                else if (t == (12 << 3)) value = op.readInt32();
                else if (t == (8 << 3)) isAdd = op.readBool();
                else op.skipField(t);
            }
            if (index < 0 || index >= mainQuest.getQuestVars().length) {
                Grasscutter.getLogger().warn("QuestVar op for m{} has bad index {}", mainQuest.getParentQuestId(), index);
                continue;
            }
            if (isAdd) mainQuest.incQuestVar(index, value);
            else mainQuest.setQuestVar(index, value);
            Grasscutter.getLogger()
                    .info("QuestVar m{}[{}] {} {}", mainQuest.getParentQuestId(), index, isAdd ? "+=" : "=", value);
        }

        session.send(new PacketQuestUpdateQuestVarRsp(req));
    }
}
