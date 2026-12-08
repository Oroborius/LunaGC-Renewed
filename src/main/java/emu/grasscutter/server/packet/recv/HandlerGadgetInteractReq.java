package emu.grasscutter.server.packet.recv;

import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.gadget.GadgetQuest;
import emu.grasscutter.game.quest.enums.QuestContent;
import emu.grasscutter.game.widget.ParametricTransformer;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.GadgetInteractReq)
public class HandlerGadgetInteractReq extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        GadgetInteractReq req = GadgetInteractReq.parseFrom(payload);

        if (req.getGadgetId() == ParametricTransformer.GADGET_ID) {
            var player = session.getPlayer();
            synchronized (player) {
                player.getParametricTransformer().interact(player, req.getGadgetEntityId(), req.getOpType());
            }
            return;
        }

        // A quest point is answered before the use is counted: counting it can remove the point.
        var target = session.getPlayer().getScene().getEntityById(req.getGadgetEntityId());
        boolean questPoint = target instanceof EntityGadget g && g.getContent() instanceof GadgetQuest;
        if (questPoint) session.getPlayer().interactWith(req.getGadgetEntityId(), req);
        session
                .getPlayer()
                .getQuestManager()
                .queueEvent(QuestContent.QUEST_CONTENT_INTERACT_GADGET, req.getGadgetId());
        session.getPlayer().getQuestManager().getSharedQuests().onInteractGadget(req.getGadgetId());
        if (!questPoint) session.getPlayer().interactWith(req.getGadgetEntityId(), req);
        // Interacting with a gadget (e.g. picking a dandelion seed) progresses the goals tracking it.
        emu.grasscutter.game.player.ProgressTriggers.onEvent(
                session.getPlayer(),
                emu.grasscutter.game.props.WatcherTriggerType.TRIGGER_GADGET_INTERACTABLE,
                req.getGadgetId(),
                1,
                0);
    }
}
