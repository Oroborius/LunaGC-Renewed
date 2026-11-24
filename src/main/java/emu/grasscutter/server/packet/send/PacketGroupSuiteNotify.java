package emu.grasscutter.server.packet.send;

import emu.grasscutter.game.quest.QuestGroupSuite;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.GroupSuiteNotifyOuterClass;
import java.util.*;

public class PacketGroupSuiteNotify extends BasePacket {

    public PacketGroupSuiteNotify(Map<Integer, Integer> activeSuites) {
        super(PacketOpcodes.GroupSuiteNotify);

        var proto = GroupSuiteNotifyOuterClass.GroupSuiteNotify.newBuilder();
        proto.putAllGroupMap(activeSuites);

        this.setData(proto);
    }

    public PacketGroupSuiteNotify(int groupId, int suiteId) {
        super(PacketOpcodes.GroupSuiteNotify);

        var proto = GroupSuiteNotifyOuterClass.GroupSuiteNotify.newBuilder();

        proto.putGroupMap(groupId, suiteId);

        this.setData(proto);
    }

    public PacketGroupSuiteNotify(Collection<QuestGroupSuite> questGroupSuites) {
        super(PacketOpcodes.GroupSuiteNotify);

        var proto = GroupSuiteNotifyOuterClass.GroupSuiteNotify.newBuilder();

        questGroupSuites.forEach(i -> proto.putGroupMap(i.getGroup(), i.getSuite()));

        this.setData(proto);
    }
}
