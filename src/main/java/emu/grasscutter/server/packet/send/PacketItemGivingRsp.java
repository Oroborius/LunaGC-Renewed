package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.ItemGivingRspOuterClass.ItemGivingRsp;

public final class PacketItemGivingRsp extends BasePacket {
    public PacketItemGivingRsp() {
        this(0, Mode.FAILURE);
    }

    public PacketItemGivingRsp(int value, Mode mode) {
        super(PacketOpcodes.ItemGivingRsp);

        var packet = ItemGivingRsp.newBuilder().setRetcode(mode == Mode.FAILURE ? 1 : 0);
        if (mode == Mode.EXACT_SUCCESS) {
            packet.setGivingId(value);
        } else if (mode == Mode.GROUP_SUCCESS) {
            packet.setGivingGroupId(value);
        }

        this.setData(packet);
    }

    /**
     * Creates a response for a giving action.
     *
     * @param givingId The giving action ID.
     * @param groupId The matched giving group ID, or 0 for an exact giving.
     * @param success Whether the items were accepted.
     */
    public PacketItemGivingRsp(int givingId, int groupId, boolean success) {
        super(PacketOpcodes.ItemGivingRsp);

        this.setData(
                ItemGivingRsp.newBuilder()
                        .setRetcode(success ? 0 : 1)
                        .setGivingId(givingId)
                        .setGivingGroupId(groupId));
    }

    public enum Mode {
        GROUP_SUCCESS,
        EXACT_SUCCESS,
        FAILURE
    }
}
