package emu.grasscutter.game.ability.actions;

import com.google.protobuf.ByteString;
import emu.grasscutter.data.binout.AbilityModifier.AbilityModifierAction;
import emu.grasscutter.data.common.DynamicFloat;
import emu.grasscutter.game.ability.Ability;
import emu.grasscutter.game.entity.*;
import emu.grasscutter.game.props.FightProperty;
import emu.grasscutter.server.packet.send.PacketServerGlobalValueChangeNotify;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;

@AbilityAction(AbilityModifierAction.Type.SetGlobalValue)
public final class ActionSetGlobalValue extends AbilityActionHandler {

    @Override
    public boolean execute(
            Ability ability, AbilityModifierAction action, ByteString abilityData, GameEntity target) {
                // A random roll is made by the client; sending a value here would overwrite it.
                if (action.randomInRange) return true;

                var owner = ability.getOwner();
                var properties = new Object2FloatOpenHashMap<String>();

                for (var property : FightProperty.values()) {
                    var name = property.name();
                    var value = owner.getFightProperty(property);
                    properties.put(name, value);
                }

                properties.putAll(ability.getAbilitySpecials());

                var valueKey = action.key;
                // The ability data leaves "value" out when it is 0 (a counter or cooldown reset).
                // The shared `ratio` field defaults to 1 for other actions, so check for that default.
                float computedValue =
                        action.ratio == DynamicFloat.ONE ? 0f : action.ratio.get(properties, 0f);
                if (action.useLimitRange) {
                    // Clamp into the configured range (an omitted value starts at the minimum).
                    // A bound left out of the data stays the shared ZERO default: don't apply it.
                    if (action.minValue != DynamicFloat.ZERO)
                        computedValue = Math.max(computedValue, action.minValue.get(properties, 0f));
                    if (action.maxValue != DynamicFloat.ZERO)
                        computedValue = Math.min(computedValue, action.maxValue.get(properties, 0f));
                }
                target.getGlobalAbilityValues().put(valueKey, computedValue);
                target.onAbilityValueUpdate();

            target.getScene().getHost().sendPacket(new PacketServerGlobalValueChangeNotify(target, valueKey, computedValue));
        return true;
    }
}
