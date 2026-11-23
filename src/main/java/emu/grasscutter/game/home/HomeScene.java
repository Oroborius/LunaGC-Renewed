package emu.grasscutter.game.home;

import emu.grasscutter.data.excels.scene.SceneData;
import emu.grasscutter.game.entity.EntityHomeAnimal;
import emu.grasscutter.game.entity.GameEntity;
import emu.grasscutter.game.entity.Rebornable;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.world.Scene;
import emu.grasscutter.net.proto.OtherPlayerEnterHomeNotifyOuterClass.OtherPlayerEnterHomeNotify;
import emu.grasscutter.net.proto.VisionTypeOuterClass;
import emu.grasscutter.server.packet.send.*;
import java.util.ArrayList;
import java.util.List;

public class HomeScene extends Scene {
    public HomeScene(HomeWorld world, SceneData sceneData) {
        super(world, sceneData);
        this.setDontDestroyWhenEmpty(true);
    }

    public void sendHomeState(Player player) {
        var world = getWorld();
        if (!player.isHasSentInitPacketInHome()) {
            player.setHasSentInitPacketInHome(true);

            if (world.getHost().isOnline()
                    && !world.getHost().equals(player)) {
                world
                        .getHost()
                        .sendPacket(
                                new PacketOtherPlayerEnterOrLeaveHomeNotify(
                                        player,
                                        OtherPlayerEnterHomeNotify.Reason.ENTER));
            }
        }

        List<Integer> arrangementSceneIds = new ArrayList<>();
        arrangementSceneIds.add(player.getSceneId());

        int indoorSceneId = world.getActiveIndoorSceneId();
        if (indoorSceneId > 0 && indoorSceneId != player.getSceneId()) {
            arrangementSceneIds.add(indoorSceneId);
        }

        player.sendPacket(new PacketHomeGetArrangementInfoRsp(player, arrangementSceneIds));

        player.sendPacket(new PacketHomeBasicInfoNotify(player, false));
        player.sendPacket(new PacketPlayerHomeCompInfoNotify(player));
        player.sendPacket(new PacketHomeComfortInfoNotify(player));
        player.sendPacket(new PacketHomeResourceNotify(player));
        player.sendPacket(new PacketHomeMarkPointNotify(player));

        world.ifHost(
                player,
                owner -> {
                    owner.sendPacket(new PacketHomeAvatarRewardEventNotify(owner));
                    owner.sendPacket(new PacketHomeAvatarSummonAllEventNotify(owner));
                });
    }

    @Override
    public boolean isPaused() {
        return false;
    }

    @Override
    public HomeWorld getWorld() {
        return (HomeWorld) super.getWorld();
    }

    public GameHome getHome() {
        return this.getWorld().getHome();
    }

    public HomeSceneItem getSceneItem() {
        return this.getHome().getHomeSceneItem(this.getId());
    }

    @Override
    public void setPaused(boolean paused) {}

    @Override
    public void onTick() {
        this.getEntities()
                .values()
                .forEach(gameEntity -> gameEntity.onTick(this.getSceneTimeSeconds()));

        this.finishLoading();
        if (this.tickCount++ % 10 == 0) this.broadcastPacket(new PacketSceneTimeNotify(this));
    }

    public void onEnterEditModeFinish() {
        this.removeEntities(
                this.getEntities().values().stream()
                        .filter(gameEntity -> gameEntity instanceof EntityHomeAnimal)
                        .toList(),
                VisionTypeOuterClass.VisionType.VisionType_VISION_REMOVE);
    }

    public void onLeaveEditMode() {
        this.addEntities(this.getSceneItem().getAnimals(this));
    }

    @Override
    public void killEntity(GameEntity target, int attackerId) {
        if (target instanceof Rebornable rebornable) {
            rebornable.onAiKillSelf(); // Teapot animals will not die. They will revive!
            return;
        }

        super.killEntity(target, attackerId);
    }

    @Override
    public void checkNpcGroup() {}

    @Override
    public void checkSpawns() {}

    @Override
    public void addItemEntity(int itemId, int amount, GameEntity bornForm) {}

    @Override
    public void loadNpcForPlayerEnter(Player player) {}
}
