package emu.grasscutter.server.packet.send;

import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;

public final class PacketCityReputationLevelupNotify extends BasePacket {
    public PacketCityReputationLevelupNotify(int cityId, int level) {
        super(PacketOpcodes.CityReputationLevelupNotify);
        setData(UnknownFieldSet.newBuilder()
                .addField(4, UnknownFieldSet.Field.newBuilder().addVarint(cityId).build())
                .addField(13, UnknownFieldSet.Field.newBuilder().addVarint(level).build())
                .build().toByteArray());
    }
}
