package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;

/** Wish summary. 7.0 layout: is_new = 14 (bool). */
public class PacketGachaSimpleInfoNotify extends BasePacket {
    public PacketGachaSimpleInfoNotify(boolean isNew) {
        super(PacketOpcodes.GachaSimpleInfoNotify);
        // Field 14, varint: tag 0x70.
        this.setData(isNew ? new byte[] {0x70, 0x01} : new byte[0]);
    }
}
