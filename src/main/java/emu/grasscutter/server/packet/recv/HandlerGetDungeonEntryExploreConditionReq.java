package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.net.packet.*;
import static emu.grasscutter.game.dungeons.enums.DungeonEntryCondCombType.DUNGEON_ENTRY_COND_COMB_LOGIC_OR;
import static emu.grasscutter.net.proto.DungeonEntryBlockReasonOuterClass.DungeonEntryBlockReason.*;
import emu.grasscutter.net.proto.GetDungeonEntryExploreConditionReqOuterClass.GetDungeonEntryExploreConditionReq;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketDungeonEntryToBeExploreNotify;
import emu.grasscutter.server.packet.send.PacketGetDungeonEntryExploreConditionRsp;

@Opcodes(PacketOpcodes.GetDungeonEntryExploreConditionReq)
public class HandlerGetDungeonEntryExploreConditionReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var req = GetDungeonEntryExploreConditionReq.parseFrom(payload);

        var player = session.getPlayer();
        var entry = GameData.getDungeonEntryDataMap().get(req.getDungeonEntryConfigId());
        if (entry == null || entry.getSceneId() != req.getSceneId()
                || entry.getDungeonEntryId() != req.getDungeonEntryScenePointId()) {
            session.send(new PacketGetDungeonEntryExploreConditionRsp(DUNGEON_ENTRY_REASON_NONE, 0));
            return;
        }

        int requiredLevel = entry.getLevelCondition();
        int requiredQuest = entry.getQuestCondition();
        var quest = requiredQuest == 0 ? null : player.getQuestManager().getQuestById(requiredQuest);
        boolean questFinished = quest != null && quest.getState() == QuestState.QUEST_STATE_FINISHED;
        boolean rankMet = requiredLevel > 0 && player.getLevel() >= requiredLevel;
        boolean eitherSuffices = entry.getCondComb() == DUNGEON_ENTRY_COND_COMB_LOGIC_OR;
        if (requiredLevel > 0 && !rankMet && !(eitherSuffices && questFinished)) {
            session.send(new PacketGetDungeonEntryExploreConditionRsp(DUNGEON_ENTRY_REASON_LEVEL, requiredLevel));
            return;
        }
        if (requiredQuest > 0 && !questFinished && !(eitherSuffices && rankMet)) {
            session.send(new PacketGetDungeonEntryExploreConditionRsp(DUNGEON_ENTRY_REASON_QUEST, requiredQuest));
            return;
        }

        session.send(new PacketGetDungeonEntryExploreConditionRsp(DUNGEON_ENTRY_REASON_NONE, 0));
        if (!player.getUnlockedScenePoints(entry.getSceneId()).contains(entry.getDungeonEntryId())) {
            session.send(new PacketDungeonEntryToBeExploreNotify(
                    entry.getDungeonEntryId(), entry.getSceneId(), entry.getId()));
        }
    }
}
