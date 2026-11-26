package emu.grasscutter.game.entity.gadget;

import emu.grasscutter.game.dungeons.challenge.WorldChallenge;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.net.proto.InterOpTypeOuterClass.InterOpType;
import emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType;
import emu.grasscutter.net.proto.ResinCostTypeOuterClass;
import emu.grasscutter.net.proto.SceneGadgetInfoOuterClass.SceneGadgetInfo;
import emu.grasscutter.server.packet.send.PacketGadgetInteractRsp;

public final class GadgetRewardStatue extends GadgetContent {

    public GadgetRewardStatue(EntityGadget gadget) {
        super(gadget);
    }

    public boolean onInteract(Player player, GadgetInteractReq req) {
        var interact = InteractType.InteractType_INTERACT_OPEN_STATUE;
        if (req.getOpType() == InterOpType.InterOpType_INTER_OP_START) {
            player.sendPacket(new PacketGadgetInteractRsp(getGadget(), interact, req.getOpType()));
            return false;
        }

        var dungeonManager = player.getScene().getDungeonManager();

        if (player.getScene().getChallenge() instanceof WorldChallenge) {
            var useCondensed =
                    req.getResinCostType() == ResinCostTypeOuterClass.ResinCostType.ResinCostType_CONDENSE;
            dungeonManager.getStatueDrops(player, useCondensed, getGadget().getGroupId());
        }

        player.sendPacket(
                new PacketGadgetInteractRsp(getGadget(), interact, InterOpType.InterOpType_INTER_OP_FINISH));

        return false;
    }

    public void onBuildProto(SceneGadgetInfo.Builder gadgetInfo) {}
}
