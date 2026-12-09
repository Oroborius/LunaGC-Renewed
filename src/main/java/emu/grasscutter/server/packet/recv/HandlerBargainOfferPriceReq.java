package emu.grasscutter.server.packet.recv;

import emu.grasscutter.data.GameData;
import emu.grasscutter.game.quest.enums.QuestContent;
import emu.grasscutter.net.proto.BargainResultTypeOuterClass;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.BargainOfferPriceReqOuterClass.BargainOfferPriceReq;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketBargainOfferPriceRsp;

@Opcodes(PacketOpcodes.BargainOfferPriceReq)
public final class HandlerBargainOfferPriceReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var packet = BargainOfferPriceReq.parseFrom(payload);
        var player = session.getPlayer();

        // Fetch the active bargain.
        var bargainId = packet.getBargainId();
        var progress = player.getPlayerProgress();
        var bargain = progress.getBargains().get(bargainId);
        if (bargain == null) return;

        var questManager = player.getQuestManager();
        var data = GameData.getBargainDataMap().get(bargainId);
        var paidItem = data != null && data.isDeleteItem() ? data.getItemId() : 0;

        // An offer above what the player carries cannot be paid: the bargain is not advanced.
        if (paidItem != 0 && packet.getPrice() > player.getInventory().getItemCountById(paidItem)) {
            questManager.queueEvent(QuestContent.QUEST_CONTENT_ITEM_LESS_THAN_BARGAIN, bargainId, 0);
            session.send(
                    new PacketBargainOfferPriceRsp(
                            BargainResultTypeOuterClass.BargainResultType.BARGAIN_SINGLE_FAIL, bargain));
            return;
        }

        // Apply the offer.
        var result = bargain.applyOffer(packet.getPrice());

        // Queue the quest content event. A low offer only lowers the mood.
        switch (result) {
            case BARGAIN_COMPLETE_SUCC -> {
                // A won bargain costs the agreed price. A lost one is paid at the full price by the
                // quest steps that follow it.
                if (paidItem != 0) {
                    player.getInventory().removeItemById(paidItem, packet.getPrice());
                }
                questManager.queueEvent(QuestContent.QUEST_CONTENT_BARGAIN_SUCC, bargainId, 0);
            }
            case BARGAIN_COMPLETE_FAIL -> questManager.queueEvent(
                    QuestContent.QUEST_CONTENT_BARGAIN_FAIL, bargainId, 0);
            default -> {}
        }

        // Return the resulting packet.
        session.send(new PacketBargainOfferPriceRsp(result, bargain));
    }
}
