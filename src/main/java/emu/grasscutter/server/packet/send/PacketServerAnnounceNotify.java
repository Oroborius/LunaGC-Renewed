package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.AnnounceDataOuterClass.AnnounceData;
import emu.grasscutter.net.proto.*;
import emu.grasscutter.utils.Utils;
import java.util.List;

public class PacketServerAnnounceNotify extends BasePacket {

    public PacketServerAnnounceNotify(List<AnnounceDataOuterClass.AnnounceData> data) {
        super(PacketOpcodes.ServerAnnounceNotify);

        var proto = ServerAnnounceNotifyOuterClass.ServerAnnounceNotify.newBuilder();

        proto.addAllAnnounceDataList(data);

        this.setData(proto);
    }

    public PacketServerAnnounceNotify(String message, int configId) {
        this(List.of(withCenterText(
                        newAnnouncement(configId), message, 1)
                .build()));
    }

    public static AnnounceData.Builder newAnnouncement(int configId) {
        int now = Utils.getCurrentSeconds();
        return AnnounceData.newBuilder()
                .setConfigId(configId)
                .setBeginTime(now + 5)
                .setEndTime(now + 15);
    }

    public static AnnounceData.Builder withCenterText(
            AnnounceData.Builder announcement, String text, int frequency) {
        return announcement.setKFAGDOEAIPP(text).setCenterSystemFrequency(Math.max(1, frequency));
    }

    public static AnnounceData.Builder withCountdownText(
            AnnounceData.Builder announcement, String text, int frequency) {
        return announcement.setLHMGGPMCDCN(text).setCountDownFrequency(Math.max(1, frequency));
    }
}
