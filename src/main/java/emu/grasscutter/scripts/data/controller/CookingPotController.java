package emu.grasscutter.scripts.data.controller;

import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.GameEntity;
import javax.script.SimpleBindings;

/**
 * The cooking pot of the Moonfinger quest. While it is heated the client asks for 901 and 902 (the
 * two Hilichurl waves) and then 203 (done), each of them once. 201 and 202 are set by the group script
 * when a wave is defeated, so no client request may set those or skip ahead from the start.
 */
public final class CookingPotController extends EntityController {
    public static final int GADGET_ID = 71700106;

    public CookingPotController() {
        super(null, new SimpleBindings()); // No Lua functions: only client requests do anything.
    }

    @Override
    public int onClientExecuteRequest(GameEntity entity, int param1, int param2, int param3) {
        if (entity instanceof EntityGadget pot) {
            synchronized (pot) {
                if (isNextHeat(pot.getState(), param1)) pot.updateState(param1);
            }
        }
        return 0;
    }

    private static boolean isNextHeat(int state, int requested) {
        return switch (requested) {
            case 901 -> state == 204;
            // Normally from 201 and 202. The pot takes no heat while a wave stands, but a request that
            // does arrive early must not be lost, because the client never sends it again.
            case 902 -> state == 201 || state == 901;
            // 201: if both waves are out, the script's two "defeated" triggers run in either order.
            case 203 -> state == 202 || state == 902 || state == 201;
            default -> false;
        };
    }
}
