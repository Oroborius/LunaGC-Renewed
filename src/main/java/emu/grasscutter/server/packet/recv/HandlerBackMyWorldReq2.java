package emu.grasscutter.server.packet.recv;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.RetcodeOuterClass;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketBackMyWorldRsp;

/**
 * 7.0 "leave co-op" / "back to my world".
 *
 * <p>Observed in the 4-client co-op test: a guest pressing "leave" sent cmd 23440 (empty body),
 * which arrived unhandled because LunaGC mapped {@code BackMyWorldReq} to 22465, so the guest was
 * left stuck in the host's world. (Host "return to single-player" appears to use a different,
 * still-unmapped message and is not addressed here.)
 *
 * <p>Routing matters: {@link HandlerBackMyWorldReq} (22465) forwards every leave through
 * {@code HomeWorldMPSystem.leaveCoop}, which rejects any world that is not a {@code HomeWorld}.
 * Overworld co-op must therefore use {@code MultiplayerSystem.leaveCoop}; only teapot (HomeWorld)
 * co-op uses {@code HomeWorldMPSystem}.
 */
@Opcodes(PacketOpcodes.BackMyWorldReq2)
public class HandlerBackMyWorldReq2 extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        var player = session.getPlayer();

        boolean inHome =
                player.getCurHomeWorld() != null && player.getCurHomeWorld().isInHome(player);

        boolean result;
        if (inHome) {
            int prevScene = player.getPrevScene();
            // Teapot realms occupy scene ids 2000..2400; fall back to the main overworld.
            if (prevScene >= 2000 && prevScene <= 2400) {
                prevScene = 3;
            }
            result = session.getServer().getHomeWorldMPSystem().leaveCoop(player, prevScene);
        } else {
            result = session.getServer().getMultiplayerSystem().leaveCoop(player);
        }

        Grasscutter.getLogger()
                .info("[CoopLeave] uid {} leave-coop (inHome={}) -> {}", player.getUid(), inHome, result);

        session.send(
                new PacketBackMyWorldRsp(
                        result ? 0 : RetcodeOuterClass.Retcode.RET_FAIL_VALUE));
    }
}
