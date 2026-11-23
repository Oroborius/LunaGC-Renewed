package emu.grasscutter.game.gallery;

import emu.grasscutter.data.GameData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.net.packet.BasePacket;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.GANBOELABIEOuterClass.GANBOELABIE;
import emu.grasscutter.net.proto.GalleryStartNotifyOuterClass.GalleryStartNotify;
import emu.grasscutter.net.proto.GalleryStopNotifyOuterClass.GalleryStopNotify;
import emu.grasscutter.net.proto.GalleryStopReasonOuterClass.GalleryStopReason;
import emu.grasscutter.scripts.constants.EventType;
import emu.grasscutter.scripts.data.ScriptArgs;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.luaj.vm2.LuaTable;

public final class SceneGalleryManager {
    private record ActiveGallery(int ownerUid, int controlGroupId, int endTime,
            WindFieldGalleryScore windField, SumoGalleryScore sumo) {}

    private final Scene scene;
    private final Map<Integer, ActiveGallery> activeGalleries = new HashMap<>();

    public SceneGalleryManager(Scene scene) {
        this.scene = scene;
    }

    public synchronized boolean start(int galleryId) {
        var config = GameData.getGalleryDataMap().get(galleryId);
        var players = List.copyOf(scene.getPlayers());
        if (config == null || config.getSceneId() != scene.getId()
                || players.isEmpty() || activeGalleries.containsKey(galleryId)) {
            return false;
        }

        var host = scene.getWorld().getHost();
        int ownerUid = players.contains(host) ? host.getUid() : players.get(0).getUid();
        int startTime = (int) Instant.now().getEpochSecond();
        int endTime = config.getDuration() > 0 ? startTime + config.getDuration() : 0;
        var windField = "GALLERY_TYPE_WIND_FIELD".equals(config.getType())
                ? new WindFieldGalleryScore() : null;
        var sumo = "GALLERY_TYPE_SUMO_COMBAT".equals(config.getType())
                ? new SumoGalleryScore(config.getParam()) : null;
        activeGalleries.put(galleryId, new ActiveGallery(ownerUid, config.getControlGroupId(), endTime,
                windField, sumo));

        var initialize = new BasePacket(PacketOpcodes._GalleryInitNotify);
        initialize.setData(GANBOELABIE.newBuilder().setGalleryId(galleryId));
        scene.broadcastPacket(initialize);

        int hudStartTime = windField != null || sumo != null ? scene.getSceneTimeSeconds() : startTime;
        int hudEndTime = endTime == 0 ? 0 : hudStartTime + config.getDuration();
        var packet = new BasePacket(PacketOpcodes.GalleryStartNotify);
        packet.setData(GalleryStartNotify.newBuilder()
                .setGalleryId(galleryId)
                .setStartTime(hudStartTime)
                .setEndTime(hudEndTime)
                .setOwnerUid(ownerUid)
                .setPlayerCount(players.size()));
        scene.broadcastPacket(packet);
        scene.getScriptManager().callEvent(new ScriptArgs(config.getControlGroupId(),
                EventType.EVENT_GALLERY_START, galleryId));
        return true;
    }

    public synchronized boolean updateScore(int galleryId, LuaTable update) {
        var gallery = activeGalleries.get(galleryId);
        if (gallery == null) {
            return false;
        }
        if (gallery.windField() != null) {
            return gallery.windField().update(scene, update);
        }
        return gallery.sumo() != null && gallery.sumo().update(scene, gallery.ownerUid(), update);
    }

    public synchronized boolean stop(int galleryId, boolean failed) {
        return stop(galleryId, failed
                ? GalleryStopReason.GalleryStopReason_GALLERY_STOP_LUA_INTERRUPT_FAIL
                : GalleryStopReason.GalleryStopReason_GALLERY_STOP_LUA_INTERRUPT_SUCCESS, failed);
    }

    public synchronized void onTick() {
        if (activeGalleries.isEmpty()) {
            return;
        }
        long now = Instant.now().getEpochSecond();
        var expired = activeGalleries.entrySet().stream()
                .filter(entry -> entry.getValue().endTime() != 0 && entry.getValue().endTime() <= now)
                .map(Map.Entry::getKey)
                .toList();
        for (int galleryId : expired) {
            stop(galleryId, GalleryStopReason.GalleryStopReason_GALLERY_STOP_TIMEUP, true);
        }
    }

    public synchronized void onPlayerLeave(Player player) {
        var owned = activeGalleries.entrySet().stream()
                .filter(entry -> entry.getValue().ownerUid() == player.getUid())
                .map(Map.Entry::getKey)
                .toList();
        for (int galleryId : owned) {
            stop(galleryId, GalleryStopReason.GalleryStopReason_GALLERY_STOP_OWNER_LEAVE_SCENE, true);
        }
    }

    private boolean stop(int galleryId, GalleryStopReason reason, boolean failed) {
        var gallery = activeGalleries.remove(galleryId);
        if (gallery == null) {
            return false;
        }
        var packet = new BasePacket(PacketOpcodes.GalleryStopNotify);
        packet.setData(GalleryStopNotify.newBuilder().setGalleryId(galleryId).setStopReason(reason));
        scene.broadcastPacket(packet);
        scene.getScriptManager().callEvent(new ScriptArgs(gallery.controlGroupId(),
                EventType.EVENT_GALLERY_STOP, galleryId, failed ? 1 : 0).setParam3(reason.getNumber()));
        return true;
    }
}
