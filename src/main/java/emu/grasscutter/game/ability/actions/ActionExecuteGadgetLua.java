package emu.grasscutter.game.ability.actions;

import com.google.protobuf.ByteString;
import emu.grasscutter.data.binout.AbilityModifier.AbilityModifierAction;
import emu.grasscutter.game.ability.Ability;
import emu.grasscutter.game.ability.PredicateEvaluator;
import emu.grasscutter.game.entity.GameEntity;
import java.util.List;
import java.util.Map;

@AbilityAction(AbilityModifierAction.Type.ExecuteGadgetLua)
public class ActionExecuteGadgetLua extends AbilityActionHandler {
    @Override
    public boolean execute(
            Ability ability, AbilityModifierAction action, ByteString abilityData, GameEntity target) {
        var owner = ability.getOwner();
        var recipient = "Target".equals(action.target) ? target : owner;
        if (recipient == null || recipient.getEntityController() == null) return false;

        @SuppressWarnings("unchecked")
        var predicates = (List<Map<String, Object>>) (List<?>) action.predicates;
        if (!PredicateEvaluator.all(predicates, ability, owner, target, action)) return true;

        var param1 = action.param1.getInt(ability);
        var param2 = action.param2.getInt(ability);
        var param3 = action.param3.getInt(ability);
        recipient.onClientExecuteRequest(param1, param2, param3);
        return true;
    }
}
