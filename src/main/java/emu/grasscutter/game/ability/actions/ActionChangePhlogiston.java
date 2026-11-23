package emu.grasscutter.game.ability.actions;

import com.google.protobuf.ByteString;
import emu.grasscutter.data.binout.AbilityModifier;
import emu.grasscutter.game.ability.Ability;
import emu.grasscutter.game.entity.EntityVehicle;
import emu.grasscutter.game.entity.GameEntity;
import emu.grasscutter.server.packet.send.PacketVehiclePhlogistonPointsNotify;

@AbilityAction(AbilityModifier.AbilityModifierAction.Type.ChangePhlogiston)
public final class ActionChangePhlogiston extends AbilityActionHandler {
    @Override
    public boolean execute(Ability ability, AbilityModifier.AbilityModifierAction action,
            ByteString abilityData, GameEntity target) {
        var player = ability.getPlayerOwner();
        if (player == null) {
            return false;
        }

        boolean add = "Add".equals(action.determineType);
        boolean set = "Set".equals(action.determineType);
        float amount = action.ratio.get(ability);
        if (!Float.isFinite(amount)) {
            return false;
        }
        float change = add || set ? amount : -(amount == 0f ? 5f : amount);

        EntityVehicle vehicle = target instanceof EntityVehicle targetVehicle ? targetVehicle
                : ability.getOwner() instanceof EntityVehicle ownerVehicle ? ownerVehicle : null;
        if (vehicle != null && vehicle.getOwner() == player) {
            float current = vehicle.getCurPhlogiston();
            if (add || set || current > 0f) {
                float updated = Math.max(0f, Math.min(50f, set ? amount : current + change));
                if (updated != current) {
                    vehicle.setCurPhlogiston(updated);
                    player.sendPacket(new PacketVehiclePhlogistonPointsNotify(vehicle));
                }
                return true;
            }
        }

        player.addPhlogistonValue(set ? amount - player.getPhlogistonValue() : change);
        return true;
    }
}
