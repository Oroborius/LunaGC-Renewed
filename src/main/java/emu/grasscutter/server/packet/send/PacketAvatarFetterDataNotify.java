package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.avatar.Avatar;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.AvatarFetterDataNotifyOuterClass.AvatarFetterDataNotify;
import emu.grasscutter.net.proto.AvatarFetterInfoOuterClass.AvatarFetterInfo;

public class PacketAvatarFetterDataNotify extends BasePacket {

    public PacketAvatarFetterDataNotify(Iterable<Avatar> avatars) {
        super(PacketOpcodes.AvatarFetterDataNotify);
        var proto = AvatarFetterDataNotify.newBuilder();
        for (Avatar avatar : avatars) {
            proto.putFetterInfoMap(avatar.getGuid(), avatar.buildFetterInfo().build());
        }
        this.setData(proto.build());
    }

    public PacketAvatarFetterDataNotify(Avatar avatar) {
        super(PacketOpcodes.AvatarFetterDataNotify);

        AvatarFetterInfo.Builder avatarFetter = avatar.buildFetterInfo();

        AvatarFetterInfo avatarFetterInfo = avatarFetter.build();

        AvatarFetterDataNotify proto =
                AvatarFetterDataNotify.newBuilder()
                        .putFetterInfoMap(avatar.getGuid(), avatarFetterInfo)
                        .build();

        this.setData(proto);
    }
}
