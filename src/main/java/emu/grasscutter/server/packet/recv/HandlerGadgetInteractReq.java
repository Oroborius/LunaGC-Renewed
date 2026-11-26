package emu.grasscutter.server.packet.recv;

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

        session
                .getPlayer()
                .getQuestManager()
                .queueEvent(QuestContent.QUEST_CONTENT_INTERACT_GADGET, req.getGadgetId());
        session.getPlayer().interactWith(req.getGadgetEntityId(), req);
        // Interacting with a gadget (e.g. picking a dandelion seed) progresses the goals tracking it.
        emu.grasscutter.game.player.ProgressTriggers.onEvent(
                session.getPlayer(),
                emu.grasscutter.game.props.WatcherTriggerType.TRIGGER_GADGET_INTERACTABLE,
                req.getGadgetId(),
                1,
                0);
    }
}
