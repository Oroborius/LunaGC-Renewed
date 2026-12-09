package emu.grasscutter.game.entity.gadget;

import emu.grasscutter.game.dungeons.challenge.WorldChallenge;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.net.proto.InterOpTypeOuterClass.InterOpType;
import emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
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

        // The client sends the number of Original Resin reward batches on the finish request.
        int originalResinBatches = req.getEBEELPIEKEL() == 0 ? 1 : req.getEBEELPIEKEL();
        boolean claimed = dungeonManager != null && player.getScene().getChallenge() instanceof WorldChallenge
                && switch (req.getResinCostType()) {
                    case ResinCostType_NONE, ResinCostType_NORMAL ->
                            dungeonManager.getStatueDrops(player, false, originalResinBatches, getGadget().getGroupId());
                    case ResinCostType_CONDENSE ->
                            dungeonManager.getStatueDrops(player, true, getGadget().getGroupId());
                    case FRAGILE ->
                            dungeonManager.getStatueDrops(player, false, true, 1, getGadget().getGroupId());
                    default -> false;
                };
        var response = claimed
                ? new PacketGadgetInteractRsp(getGadget(), interact, InterOpType.InterOpType_INTER_OP_FINISH)
                : new PacketGadgetInteractRsp(getGadget().getId(), getGadget().getGadgetId(), interact,
                        Retcode.RET_FAIL_VALUE);
        player.sendPacket(response);

        return false;
    }

    public void onBuildProto(SceneGadgetInfo.Builder gadgetInfo) {}
}
