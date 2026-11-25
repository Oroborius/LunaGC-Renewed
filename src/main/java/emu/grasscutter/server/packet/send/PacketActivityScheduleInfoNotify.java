package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.game.activity.ActivityConfigItem;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.utils.helpers.DateHelper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Collection;

/**
 * Event schedule pushed at login.
 *
 * <p>The 7.0 client reads the schedule list on field 9 and the remaining sea lamp count on 14.
 * Each entry is read as is_open 5, schedule_id 2, begin_time 6, end_time 10 and activity_id 12.
 * The generated classes use other numbers for both levels, so the list never reached the client,
 * and remapping only the outer field made the client fail to load the entries.
 */
public class PacketActivityScheduleInfoNotify extends BasePacket {
    private static final int FIELD_SCHEDULE_LIST = 9;
    private static final int ENTRY_IS_OPEN = 5;
    private static final int ENTRY_SCHEDULE_ID = 2;
    private static final int ENTRY_BEGIN_TIME = 6;
    private static final int ENTRY_END_TIME = 10;
    private static final int ENTRY_ACTIVITY_ID = 12;

    public PacketActivityScheduleInfoNotify(Collection<ActivityConfigItem> activityConfigItemList) {
        super(PacketOpcodes.ActivityScheduleInfoNotify);
        try {
            var bytes = new ByteArrayOutputStream();
            var out = CodedOutputStream.newInstance(bytes);
            for (var item : activityConfigItemList) {
                var eb = new ByteArrayOutputStream();
                var e = CodedOutputStream.newInstance(eb);
                if (item.getScheduleId() != 0) e.writeUInt32(ENTRY_SCHEDULE_ID, item.getScheduleId());
                e.writeBool(ENTRY_IS_OPEN, true);
                e.writeUInt32(ENTRY_BEGIN_TIME, DateHelper.getUnixTime(item.getBeginTime()));
                e.writeUInt32(ENTRY_END_TIME, DateHelper.getUnixTime(item.getEndTime()));
                if (item.getActivityId() != 0) e.writeUInt32(ENTRY_ACTIVITY_ID, item.getActivityId());
                e.flush();
                out.writeByteArray(FIELD_SCHEDULE_LIST, eb.toByteArray());
            }
            out.flush();
            this.setData(bytes.toByteArray());
        } catch (IOException ex) {
            this.setData(new byte[0]);
        }
    }
}
