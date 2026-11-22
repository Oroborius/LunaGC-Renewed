package emu.grasscutter.server.packet.recv;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.server.game.GameSession;

@Opcodes(PacketOpcodes.UiSettingInputTypeNotify)
public class HandlerUiSettingInputTypeNotify extends PacketHandler {

    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        // SB-27 diagnostics: what the client reports when the control type changes.
        emu.grasscutter.Grasscutter.getLogger()
                .info(
                        "UiSettingInputTypeNotify: fields=[{}] hex={}",
                        emu.grasscutter.server.game.GameServerPacketHandler.describeWire(payload),
                        java.util.HexFormat.of().formatHex(payload));
    }
}
