package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.data.GameData;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

public class PacketHomeGetBlueprintSlotInfoRsp extends BasePacket {
    public PacketHomeGetBlueprintSlotInfoRsp() throws IOException {
        super(PacketOpcodes.HomeGetBlueprintSlotInfoRsp);

        int[] slotIds = GameData.getHomeWorldBlueprintSlotDataMap().keySet().toIntArray();
        Arrays.sort(slotIds);
        var bytes = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(bytes);
        for (int slotId : slotIds) {
            var slotBytes = new ByteArrayOutputStream();
            var slot = CodedOutputStream.newInstance(slotBytes);
            slot.writeUInt32(5, slotId);
            slot.flush();
            output.writeByteArray(12, slotBytes.toByteArray());
        }
        output.flush();
        setData(bytes.toByteArray());
    }
}
