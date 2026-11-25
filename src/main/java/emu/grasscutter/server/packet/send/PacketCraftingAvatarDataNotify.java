package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;

/**
 * Crafting avatar lists (two repeated fields, 1 and 15) read by the crafting bench page. The page
 * only finishes setting up its buttons once this has been received at login; an empty message
 * gives the client two empty lists.
 */
public final class PacketCraftingAvatarDataNotify extends BasePacket {
    public PacketCraftingAvatarDataNotify() {
        super(PacketOpcodes.CraftingAvatarDataNotify);
        this.setData(new byte[0]);
    }
}
