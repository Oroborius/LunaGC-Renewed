package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.BeginCameraSceneLookNotifyOuterClass.BeginCameraSceneLookNotify;

public final class PacketBeginCameraSceneLookNotify extends BasePacket {
    public PacketBeginCameraSceneLookNotify(BeginCameraSceneLookNotify parameters) {
        super(PacketOpcodes.BeginCameraSceneLookNotify);
        setData(parameters);
    }
}
