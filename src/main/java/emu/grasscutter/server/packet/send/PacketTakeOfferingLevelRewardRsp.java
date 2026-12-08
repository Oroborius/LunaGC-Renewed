package emu.grasscutter.server.packet.send;

import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.ItemParamOuterClass.ItemParam;
import java.util.List;

public class PacketTakeOfferingLevelRewardRsp extends BasePacket {
    public PacketTakeOfferingLevelRewardRsp(int retcode, int offeringId, int level, List<ItemParamData> items) {
        super(PacketOpcodes.TakeOfferingLevelRewardRsp);
        var response = UnknownFieldSet.newBuilder()
                .mergeVarintField(3, offeringId)
                .mergeVarintField(5, level);
        if (retcode != 0) response.mergeVarintField(8, retcode);
        for (var item : items) {
            var param = ItemParam.newBuilder().setItemId(item.getId()).setCount(item.getCount()).build();
            response.mergeLengthDelimitedField(14, param.toByteString());
        }
        setData(response.build().toByteArray());
    }
}
