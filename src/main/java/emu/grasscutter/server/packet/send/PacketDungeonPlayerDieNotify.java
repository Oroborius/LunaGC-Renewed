package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.entity.EntityBaseGadget;
import emu.grasscutter.game.entity.EntityMonster;
import emu.grasscutter.game.entity.GameEntity;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.DungeonPlayerDieNotifyOuterClass.DungeonPlayerDieNotify;
import emu.grasscutter.net.proto.PlayerDieTypeOuterClass.PlayerDieType;

public class PacketDungeonPlayerDieNotify extends BasePacket {

    public PacketDungeonPlayerDieNotify(
            PlayerDieType playerDieType,
            int killerId,
            int dungeonId,
            int waitTime,
            int reviveCount,
            GameEntity killer) {
        super(PacketOpcodes.DungeonPlayerDieNotify);

        DungeonPlayerDieNotify.Builder proto =
                DungeonPlayerDieNotify.newBuilder()
                        .setDieType(playerDieType)
                        .setReviveCount(reviveCount)
                        .setWaitTime(waitTime)
                        .setDungeonId(dungeonId)
                        .setMurdererEntityId(killerId);

        if (killer instanceof EntityBaseGadget gadget) {
            proto.setGadgetId(gadget.getGadgetId());
        } else if (killer instanceof EntityMonster monster) {
            proto.setMonsterId(monster.getEntityTypeId());
        }

        this.setData(proto.build());
    }
}
