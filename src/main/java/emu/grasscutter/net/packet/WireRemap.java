package emu.grasscutter.net.packet;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.net.proto.BuyBattlePassLevelReqOuterClass.BuyBattlePassLevelReq;
import emu.grasscutter.net.proto.BuyBattlePassLevelRspOuterClass.BuyBattlePassLevelRsp;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * SB-43: field renumbering between the server's generated protos and the 7.0 client.
 *
 * <p>For a few dozen messages the generated (older) protos use different top-level field numbers
 * than the 7.0 client, so fields were silently lost (e.g. shop counts, gadget slots, achievement
 * rewards). Instead of hand-editing generated classes, outgoing payloads are rewritten
 * server-field -> client-field, and incoming payloads client-field -> server-field, at the
 * protobuf wire level (wire types are unchanged; a target of 0 drops the field). Only mappings
 * verified against the 7.0 client's layout are listed; nested messages are not touched.
 */
public final class WireRemap {
    private static final Map<Integer, Map<Integer, Integer>> SEND = new HashMap<>();
    private static final Map<Integer, Map<Integer, Integer>> RECV = new HashMap<>();

    private static void send(int opcode, int... pairs) {
        var m = new HashMap<Integer, Integer>();
        for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        SEND.put(opcode, m);
    }

    private static void recv(int opcode, int... pairs) {
        var m = new HashMap<Integer, Integer>();
        for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        RECV.put(opcode, m);
    }

    static {
        // server field, client field
        send(PacketOpcodes.SceneDataNotify, 1, 9, 8, 1, 12, 7); // map_layer_info, scene_tag_id_list, level_config_name_list
        send(PacketOpcodes.ChapterStateNotify, 8, 6, 14, 10); // chapter_id, chapter_state
        send(PacketOpcodes.ActivityInfoNotify, 10, 14); // activity_info
        // ActivityScheduleInfoNotify is not remapped here: its nested entries also changed numbers,
        // so PacketActivityScheduleInfoNotify writes the 7.0 layout directly.
        send(PacketOpcodes.GetChatEmojiCollectionRsp, 10, 11, 2, 13); // chat_emoji_collection_data, retcode
        send(PacketOpcodes.GetPlayerBlacklistRsp, 13, 5, 15, 14); // retcode, blacklist
        send(PacketOpcodes.WindSeedType1Notify, 11, 6); // payload
        send(PacketOpcodes.BuyGoodsRsp, 11, 5, 5, 8, 15, 14); // retcode, goods, goods_list
        send(PacketOpcodes.GetWidgetSlotRsp, 12, 8, 14, 15); // retcode, slot_list
        send(PacketOpcodes._GetWidgetQuickSlotListRsp, 1, 15, 4, 12); // material_id_list, retcode
        send(PacketOpcodes.WidgetSlotChangeNotify, 10, 14, 12, 8); // slot, op
        send(PacketOpcodes.SetOpenStateRsp, 9, 12, 6, 10, 12, 3); // retcode, key, value
        send(PacketOpcodes.TakeAchievementRewardRsp, 1, 5, 9, 12, 10, 13); // retcode, id_list, item_list
        send(PacketOpcodes.TakeAchievementGoalRewardRsp, 4, 3, 13, 6, 5, 12);
        send(PacketOpcodes.DungeonWayPointActivateRsp, 8, 9, 5, 13); // way_point_id, retcode
        // retcode, avatar_guid, combine_count, combine_id, result list, cost list
        send(PacketOpcodes.CombineRsp, 14, 9, 4, 10, 8, 1, 5, 11, 6, 4, 15, 13);
        send(PacketOpcodes.HomeKickPlayerRsp, 3, 4, 13, 8, 2, 12); // target_uid, retcode, is_kick_all
        send(PacketOpcodes.GetProfilePictureDataRsp, 11, 10, 4, 11); // retcode, special list
        send(PacketOpcodes.WidgetCoolDownNotify, 7, 10); // normal cool-down list
        send(PacketOpcodes.BuyBattlePassLevelRsp, BuyBattlePassLevelRsp.RETCODE_FIELD_NUMBER, 1);
        // client field, server field
        recv(PacketOpcodes.BuyBattlePassLevelReq, 9, BuyBattlePassLevelReq.BUY_LEVEL_FIELD_NUMBER);
        recv(PacketOpcodes.SetWidgetSlotReq, 6, 5, 13, 14); // op, tag_list
        recv(PacketOpcodes.McoinExchangeHcoinReq, 8, 2, 14, 6); // hcoin, mcoin_cost (equal on 1:1)
        recv(PacketOpcodes.SetPlayerPropReq, 11, 14); // prop_list
        recv(PacketOpcodes.GetFriendShowAvatarInfoReq, 6, 4); // uid
        recv(PacketOpcodes.CombineReq, 13, 7, 4, 12); // avatar_guid, combine_count (combine_id is 8 on both)
        recv(PacketOpcodes.HomeKickPlayerReq, 1, 8, 15, 2); // target_uid, is_kick_all
    }

    public static byte[] outgoing(int opcode, byte[] data) {
        var m = SEND.get(opcode);
        return m == null || data == null ? data : rewrite(opcode, data, m);
    }

    public static byte[] incoming(int opcode, byte[] data) {
        var m = RECV.get(opcode);
        return m == null || data == null ? data : rewrite(opcode, data, m);
    }

    private static byte[] rewrite(int opcode, byte[] b, Map<Integer, Integer> map) {
        try {
            var out = new ByteArrayOutputStream(b.length + 8);
            int i = 0;
            while (i < b.length) {
                int start = i;
                long key = 0;
                int shift = 0;
                while (true) {
                    int x = b[i++] & 0xff;
                    key |= (long) (x & 0x7f) << shift;
                    if ((x & 0x80) == 0) break;
                    shift += 7;
                }
                int field = (int) (key >>> 3), wt = (int) (key & 7);
                int bodyStart = i;
                switch (wt) {
                    case 0 -> {
                        while ((b[i++] & 0x80) != 0) {}
                    }
                    case 1 -> i += 8;
                    case 2 -> {
                        long len = 0;
                        shift = 0;
                        while (true) {
                            int x = b[i++] & 0xff;
                            len |= (long) (x & 0x7f) << shift;
                            if ((x & 0x80) == 0) break;
                            shift += 7;
                        }
                        i += (int) len;
                    }
                    case 5 -> i += 4;
                    default -> {
                        return b; // not plain protobuf: leave untouched
                    }
                }
                if (i > b.length) return b;
                Integer to = map.get(field);
                if (to == null) {
                    out.write(b, start, i - start);
                } else if (to != 0) {
                    writeVarint(out, ((long) to << 3) | wt);
                    out.write(b, bodyStart, i - bodyStart);
                }
            }
            return out.toByteArray();
        } catch (RuntimeException e) {
            Grasscutter.getLogger().warn("WireRemap: cannot rewrite opcode {}: {}", opcode, e.toString());
            return b;
        }
    }

    private static void writeVarint(ByteArrayOutputStream out, long v) {
        while ((v & ~0x7fL) != 0) {
            out.write((int) ((v & 0x7f) | 0x80));
            v >>>= 7;
        }
        out.write((int) v);
    }

    private WireRemap() {}
}
