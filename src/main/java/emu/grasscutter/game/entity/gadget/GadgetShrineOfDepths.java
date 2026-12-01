package emu.grasscutter.game.entity.gadget;

import static emu.grasscutter.net.proto.InterOpTypeOuterClass.InterOpType.InterOpType_INTER_OP_FINISH;
import static emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType.InteractType_INTERACT_CONSUM;

import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.SceneGadgetInfoOuterClass.SceneGadgetInfo;
import emu.grasscutter.net.proto.VisionTypeOuterClass.VisionType;
import emu.grasscutter.scripts.constants.ScriptGadgetState;
import emu.grasscutter.scripts.data.SceneGadget;
import emu.grasscutter.server.packet.send.PacketGadgetInteractRsp;

public final class GadgetShrineOfDepths extends GadgetContent {
    private final int keyId;

    public GadgetShrineOfDepths(EntityGadget gadget, int keyId) {
        super(gadget);
        this.keyId = keyId;
    }

    public static int getKey(EntityGadget gadget) {
        var placement = gadget.getMetaGadget();
        if (placement == null) return 0;
        return switch (gadget.getGadgetId()) {
            case 70360041 -> placement.interact_id == 2 ? 107006 : 0;
            case 70360068 -> placement.interact_id == 3 ? 107007 : 0;
            case 70900383 -> placement.interact_id == 42 ? 107008 : 0;
            case 70360363 -> placement.interact_id == 123 ? 107018 : 0;
            default -> 0;
        };
    }

    public static boolean isShrineChest(SceneGadget placement) {
        return placement != null && placement.drop_tag != null && placement.drop_tag.startsWith("灵龛");
    }

    @Override
    public synchronized boolean onInteract(Player player, GadgetInteractReq req) {
        var gate = getGadget();
        // A gate left in a non-default state by an earlier bug was already paid for: open it without a key.
        boolean paid = gate.getState() != ScriptGadgetState.Default;
        if (player != gate.getScene().getWorld().getHost()
                || player.getPosition().computeDistance(gate.getPosition()) > 8
                || (!paid && req.getOpType() == InterOpType_INTER_OP_FINISH && !player.getInventory().payItem(keyId, 1))) {
            player.sendPacket(new PacketGadgetInteractRsp(gate.getId(), gate.getGadgetId(),
                    InteractType_INTERACT_CONSUM, Retcode.RET_GADGET_INTERACT_COND_NOT_MEET_VALUE));
            return false;
        }
        if (req.getOpType() == InterOpType_INTER_OP_FINISH) {
            openGate(gate);
            player.save();
        }
        player.sendPacket(new PacketGadgetInteractRsp(gate, InteractType_INTERACT_CONSUM, req.getOpType()));
        return false;
    }

    private void openGate(EntityGadget gate) {
        var scene = gate.getScene();
        var group = scene.getScriptManager().getGroupInstanceById(gate.getGroupId());
        gate.updateState(ScriptGadgetState.GearStart);
        if (group == null) return;

        for (var placement : group.getLuaGroup().gadgets.values()) {
            if (!isShrineChest(placement) || placement.pos.computeDistance(gate.getPosition()) > 4) continue;
            if (group.getCachedGadgetState(placement) != ScriptGadgetState.ChestLocked) continue;
            var chest = scene.getEntityByConfigId(placement.config_id, gate.getGroupId());
            if (chest instanceof EntityGadget gadget) {
                gadget.updateState(ScriptGadgetState.Default);
            } else {
                group.cacheGadgetState(placement, ScriptGadgetState.Default);
            }
        }
        group.getDeadEntities().add(gate.getConfigId());
        scene.removeEntity(gate, VisionType.VisionType_VISION_REMOVE);
        group.save();
    }

    @Override
    public void onBuildProto(SceneGadgetInfo.Builder gadgetInfo) {}
}
