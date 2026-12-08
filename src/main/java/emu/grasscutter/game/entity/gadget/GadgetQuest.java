package emu.grasscutter.game.entity.gadget;

import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType;
import emu.grasscutter.net.proto.SceneGadgetInfoOuterClass.SceneGadgetInfo;
import emu.grasscutter.server.packet.send.PacketGadgetInteractRsp;

/** An interaction point used by a quest step, such as "Put the Noctilucous Jade in place". */
public final class GadgetQuest extends GadgetContent {
    public GadgetQuest(EntityGadget gadget) {
        super(gadget);
    }

    @Override
    public boolean onInteract(Player player, GadgetInteractReq req) {
        // The quest progress is counted by the packet handler. The point is removed by the step it
        // belongs to when that finishes (GameQuest), not by whoever uses it.
        player.sendPacket(
                new PacketGadgetInteractRsp(getGadget(), InteractType.InteractType_INTERACT_QUEST_GADGET));
        return false;
    }

    @Override
    public void onBuildProto(SceneGadgetInfo.Builder gadgetInfo) {}
}
