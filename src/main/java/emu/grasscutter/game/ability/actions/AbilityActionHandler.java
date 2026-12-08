package emu.grasscutter.game.ability.actions;

import java.util.stream.Collectors;

import com.google.protobuf.ByteString;
import emu.grasscutter.data.binout.AbilityModifier.AbilityModifierAction;
import emu.grasscutter.game.ability.Ability;
import emu.grasscutter.game.ability.AbilityManager;
import emu.grasscutter.game.entity.*;
import emu.grasscutter.game.entity.GameEntity;

public abstract class AbilityActionHandler {
    public abstract boolean execute(
            Ability ability, AbilityModifierAction action, ByteString abilityData, GameEntity target);

    /** For an action the client asked for by its id, as opposed to one the server chose to run. */
    public boolean executeNamedByClient(
            Ability ability, AbilityModifierAction action, ByteString abilityData, GameEntity target) {
        return this.execute(ability, action, abilityData, target);
    }

            protected AbilityManager abilityManager;
          
            public AbilityActionHandler setManager(AbilityManager mgr) {
                this.abilityManager = mgr;
                return this;
            }
    /**
     * Returns the target entity.
     *
     * @param ability The ability being invoked.
     * @param entity The entity invoking the ability.
     * @param target The target entity type.
     * @return The target entity.
     */
    protected GameEntity getTarget(Ability ability, GameEntity entity, String target) {
        return switch (target) {
            default -> throw new RuntimeException("Unknown target type: " + target);


            case "Self" -> entity;
            case "Team" -> ability.getPlayerOwner().getTeamManager().getEntity();
            case "OriginOwner" -> ability.getPlayerOwner().getTeamManager().getCurrentAvatarEntity();
            case "Owner" -> ability.getOwner();
            case "Applier" -> entity; // TODO: Validate.
            case "CurLocalAvatar" -> ability
                    .getPlayerOwner()
                    .getTeamManager()
                    .getCurrentAvatarEntity(); // TODO: Validate.
            case "CasterOriginOwner" -> null; // TODO: Figure out.
        };
    }
}
