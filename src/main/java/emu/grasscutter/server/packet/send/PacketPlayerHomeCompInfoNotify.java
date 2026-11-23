package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.player.Player;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.*;

public class PacketPlayerHomeCompInfoNotify extends BasePacket {

    public PacketPlayerHomeCompInfoNotify(Player player) {
        super(PacketOpcodes.PlayerHomeCompInfoNotify);

        var info = PlayerHomeCompInfoOuterClass.PlayerHomeCompInfo.newBuilder()
                .addAllLevelupRewardGotLevelList(player.getHomeRewardedLevels())
                .addAllSeenModuleIdList(player.getSeenRealmList())
                .setFriendEnterHomeOptionValue(player.getHome().getEnterHomeOption());
        if (player.getRealmList() != null) {
            info.addAllUnlockedModuleIdList(player.getRealmList());
        }
        this.setData(PlayerHomeCompInfoNotifyOuterClass.PlayerHomeCompInfoNotify.newBuilder()
                .setCompInfo(info));
    }
}
