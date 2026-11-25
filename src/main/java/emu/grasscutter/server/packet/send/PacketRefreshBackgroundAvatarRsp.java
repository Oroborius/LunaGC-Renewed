package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;

/**
 * Reply to RefreshBackgroundAvatarReq. The server does not schedule delayed HP recovery for
 * avatars outside the active team, so there are no pending recovery times to report; with
 * retcode 0 the reply carries no fields.
 */
public class PacketRefreshBackgroundAvatarRsp extends BasePacket {
    public PacketRefreshBackgroundAvatarRsp() {
        super(PacketOpcodes.RefreshBackgroundAvatarRsp);
        this.setData(new byte[0]);
    }
}
