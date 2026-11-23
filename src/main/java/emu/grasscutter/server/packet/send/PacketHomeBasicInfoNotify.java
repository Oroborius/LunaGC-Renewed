package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.*;

public class PacketHomeBasicInfoNotify extends BasePacket {

    public PacketHomeBasicInfoNotify(Player player, boolean editMode) {
        super(PacketOpcodes.HomeBasicInfoNotify);

        var home = player.getCurHomeWorld() == null
                ? player.getHome() : player.getCurHomeWorld().getHome();
        var owner = home.getPlayer();
        int moduleId = owner.getCurrentRealmId();
        var info = HomeBasicInfoOuterClass.HomeBasicInfo.newBuilder()
                .setCurModuleId(moduleId)
                .setIsInEditMode(editMode)
                .setHomeOwnerUid(owner.getUid())
                .setExp(home.getExp())
                .setLevel(home.getLevel())
                .setOwnerNickName(owner.getNickname());
        if (moduleId > 0) {
            info.setCurRoomSceneId(home.getHomeSceneItem(moduleId + 2000).getRoomSceneId());
        }
        var proto = HomeBasicInfoNotifyOuterClass.HomeBasicInfoNotify.newBuilder().setBasicInfo(info);

        this.setData(proto);
    }
}
