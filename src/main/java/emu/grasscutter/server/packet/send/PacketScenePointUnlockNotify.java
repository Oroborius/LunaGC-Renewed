package emu.grasscutter.server.packet.send;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.ScenePointUnlockNotifyOuterClass.ScenePointUnlockNotify;

public class PacketScenePointUnlockNotify extends BasePacket {
    public PacketScenePointUnlockNotify(int sceneId, int pointId) {
        super(PacketOpcodes.ScenePointUnlockNotify);

        ScenePointUnlockNotify.Builder p =
                ScenePointUnlockNotify.newBuilder().setSceneId(sceneId).addPointList(pointId);

        this.setData(p);
    }

    private PacketScenePointUnlockNotify(ScenePointUnlockNotify.Builder data) {
        super(PacketOpcodes.ScenePointUnlockNotify);
        this.setData(data);
    }

    /** Points a quest locked again. */
    public static PacketScenePointUnlockNotify lock(int sceneId, Iterable<Integer> pointIds) {
        return new PacketScenePointUnlockNotify(
                ScenePointUnlockNotify.newBuilder().setSceneId(sceneId).addAllLockedPointList(pointIds));
    }

    /** Points a quest shows or hides on the map. */
    public static PacketScenePointUnlockNotify visibility(
            int sceneId, Iterable<Integer> pointIds, boolean visible) {
        var data = ScenePointUnlockNotify.newBuilder().setSceneId(sceneId);
        if (visible) data.addAllUnhidePointList(pointIds);
        else data.addAllHidePointList(pointIds);
        return new PacketScenePointUnlockNotify(data);
    }

    public PacketScenePointUnlockNotify(int sceneId, Iterable<Integer> pointIds) {
        super(PacketOpcodes.ScenePointUnlockNotify);

        ScenePointUnlockNotify.Builder p =
                ScenePointUnlockNotify.newBuilder().setSceneId(sceneId).addAllPointList(pointIds);

        this.setData(p);
    }
}
