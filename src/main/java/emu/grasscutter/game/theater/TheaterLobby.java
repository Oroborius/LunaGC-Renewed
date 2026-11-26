package emu.grasscutter.game.theater;

import emu.grasscutter.data.GameData;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.world.Position;
import emu.grasscutter.game.world.Scene;

public final class TheaterLobby {
    public static final int SCENE_ID = 48000;
    public static final int DUNGEON_ID = 156;

    private static final int FANTASIA_TOME = 70350506;
    private static final int LOBBY_GROUP = 248000001;
    private static final int TOME_CONFIG_ID = 1004;
    private static final int TOME_READY_STATE = 201;

    private TheaterLobby() {}

    public static void ensureFantasiaTome(Scene scene) {
        if (!GameData.getGadgetDataMap().containsKey(FANTASIA_TOME)
                || scene.getEntities().values().stream().anyMatch(
                        entity -> entity instanceof EntityGadget gadget
                                && gadget.getGadgetId() == FANTASIA_TOME)) {
            return;
        }

        // The lobby's scene group is absent from some server resource sets.
        var tome = new EntityGadget(
                scene, FANTASIA_TOME,
                new Position(40.01f, 1.061f, 23.609f), new Position(0, 180, 0));
        tome.setBlockId(scene.getId());
        tome.setGroupId(LOBBY_GROUP);
        tome.setConfigId(TOME_CONFIG_ID);
        tome.setState(TOME_READY_STATE);
        scene.addEntity(tome);
    }
}
