package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.CutSceneBeginNotifyOuterClass.CutSceneBeginNotify;
import emu.grasscutter.net.proto.CutSceneExtraParamOuterClass.CutSceneExtraParam;
import java.util.List;

public class PacketCutsceneBeginNotify extends BasePacket {

    public PacketCutsceneBeginNotify(int cutsceneId) {
        this(cutsceneId, false, List.of());
    }

    public PacketCutsceneBeginNotify(
            int cutsceneId, boolean waitForOthers, List<CutSceneExtraParam> parameters) {
        super(PacketOpcodes.CutSceneBeginNotify);

        setData(CutSceneBeginNotify.newBuilder()
                .setCutsceneId(cutsceneId)
                .setIsWaitOthers(waitForOthers)
                .addAllExtraParamList(parameters));
    }
}
