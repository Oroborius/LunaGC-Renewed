package emu.grasscutter.game.entity.platform;

import emu.grasscutter.game.entity.*;
import emu.grasscutter.game.entity.gadget.GadgetAbility;
import emu.grasscutter.game.entity.gadget.platform.AbilityRoute;
import emu.grasscutter.game.world.*;

public class EntitySolarIsotomaElevatorPlatform extends EntityGadget {
    @SuppressWarnings("removal")
    public EntitySolarIsotomaElevatorPlatform(
            EntitySolarIsotomaClientGadget isotoma,
            Scene scene,
            int gadgetId,
            Position pos,
            Position rot) {
        super(scene, gadgetId, pos, rot);
        setOwner(isotoma);
        var combat = this.getConfigGadget() == null ? null : this.getConfigGadget().getCombat();
        if (combat != null && combat.getProperty().isUseCreatorProperty()) {
            var creator = scene.getEntityById(isotoma.getOriginalOwnerEntityId());
            if (creator instanceof EntityAvatar avatar) {
                this.getFightProperties().putAll(avatar.getFightProperties());
            }
        }
        this.setRouteConfig(new AbilityRoute(rot, false, false, pos));
        this.setContent(new GadgetAbility(this, isotoma));
    }

}
