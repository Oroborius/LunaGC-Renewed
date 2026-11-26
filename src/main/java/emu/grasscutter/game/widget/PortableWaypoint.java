package emu.grasscutter.game.widget;

import com.google.protobuf.CodedOutputStream;
import dev.morphia.annotations.Entity;
import emu.grasscutter.data.GameData;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.EnterReason;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.game.props.SceneType;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.AnchorPointDataOuterClass.AnchorPointData;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto.VisionTypeOuterClass.VisionType;
import emu.grasscutter.server.event.player.PlayerTeleportEvent.TeleportType;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

@Entity
public class PortableWaypoint {
    public static final int MATERIAL_ID = 220005;
    private static final int GADGET_ID = 70500004;
    private static final int COOLDOWN_SECONDS = 60;
    private static final int LIFETIME_SECONDS = 7 * 24 * 60 * 60;

    private int pointId;
    private int sceneId;
    private int expiresAt;
    private int usableAt;
    private Position position;
    private Position rotation;
    private transient EntityGadget gadget;

    public int place(Player player) {
        var scene = player.getScene();
        if (scene == null || scene.getWorld().getHost() != player
                || scene.getSceneType() != SceneType.SCENE_WORLD
                || scene.getId() == 4 || scene.getId() == 7 || scene.getId() == 9
                || scene.getId() == 10 || scene.getId() == 100
                || !GameData.getGadgetDataMap().containsKey(GADGET_ID)) {
            return Retcode.RET_INVALID_SCENE_TO_USE_ANCHOR_POINT_VALUE;
        }
        int now = now();
        if (usableAt > now) {
            return Retcode.RET_ITEM_IN_COOLDOWN_VALUE;
        }
        if (!player.getInventory().payItem(MATERIAL_ID, 1)) {
            return Retcode.RET_ITEM_NOT_EXIST_VALUE;
        }

        removeGadget();
        pointId = pointId == Integer.MAX_VALUE ? 1 : pointId + 1;
        sceneId = scene.getId();
        position = player.getPosition().clone();
        rotation = player.getRotation().clone();
        expiresAt = now + LIFETIME_SECONDS;
        usableAt = now + COOLDOWN_SECONDS;

        spawn(player);
        player.save();
        for (var member : scene.getWorld().getPlayers()) {
            sendTo(member);
        }
        return Retcode.RET_SUCC_VALUE;
    }

    public boolean teleport(Player player, int id) {
        return isActive() && id == pointId
                && player.getWorld().transferPlayerToScene(
                        player, sceneId, TeleportType.WAYPOINT, EnterReason.AnchorPoint, null,
                        position.clone());
    }

    public void onSceneEntered(Player player) {
        var host = player.getWorld().getHost();
        var waypoint = host.getPortableWaypoint();
        waypoint.spawn(player);
        waypoint.sendTo(player);
    }

    public void expire(Player owner) {
        if (expiresAt != 0 && !isActive()) {
            expiresAt = 0;
            removeGadget();
            if (owner.getWorld() != null && owner.getWorld().getHost() == owner) {
                for (var member : owner.getWorld().getPlayers()) {
                    sendTo(member);
                }
            }
        }
    }

    public void removeGadget() {
        if (gadget != null) {
            gadget.getScene().removeEntity(gadget, VisionType.VisionType_VISION_REMOVE);
            gadget = null;
        }
    }

    private boolean isActive() {
        return position != null && expiresAt > now();
    }

    private void spawn(Player player) {
        var scene = player.getScene();
        if (!isActive() || scene == null || scene.getId() != sceneId) {
            return;
        }
        if (gadget != null && scene.getEntityById(gadget.getId()) == gadget) {
            return;
        }
        removeGadget();
        gadget = new EntityGadget(scene, GADGET_ID, position.clone(), rotation.clone());
        gadget.buildContent();
        scene.addEntity(gadget);
    }

    private void sendTo(Player player) {
        var bytes = new ByteArrayOutputStream();
        var writer = CodedOutputStream.newInstance(bytes);
        try {
            if (isActive()) {
                writer.writeByteArray(3, AnchorPointData.newBuilder()
                        .setMaterialId(MATERIAL_ID)
                        .setAnchorPointId(pointId)
                        .setSceneId(sceneId)
                        .setEndTime(expiresAt)
                        .setPos(position.toProto())
                        .setRot(rotation.toProto())
                        .build().toByteArray());
            }
            if (usableAt > now() && player.getWorld().getHost() == player) {
                var cooldownBytes = new ByteArrayOutputStream();
                var cooldown = CodedOutputStream.newInstance(cooldownBytes);
                cooldown.writeUInt32(1, MATERIAL_ID);
                cooldown.writeUInt32(2, usableAt);
                cooldown.flush();
                writer.writeByteArray(14, cooldownBytes.toByteArray());
            }
            writer.flush();
        } catch (IOException e) {
            throw new IllegalStateException("Could not encode portable waypoint", e);
        }
        var packet = new BasePacket(PacketOpcodes.AnchorPointDataNotify);
        packet.setData(bytes.toByteArray());
        player.sendPacket(packet);
    }

    private static int now() {
        return (int) (System.currentTimeMillis() / 1000);
    }
}
