package emu.grasscutter.server.packet.send;

import com.google.protobuf.CodedOutputStream;
import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.MusicGameSettleReqOuterClass;
import emu.grasscutter.net.proto.RetcodeOuterClass;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * Music game result.
 *
 * <p>The 7.0 client reads retcode on field 4, the two result flags on 12/13, the level id on 14 and
 * the shared-song guid on 15. The old encoding put is_new_record on field 4, so every new high
 * score was shown to the player as a failed settle.
 */
public class PacketMusicGameSettleRsp extends BasePacket {
    private static final int FIELD_RETCODE = 4;
    private static final int FIELD_IS_NEW_RECORD = 13;
    private static final int FIELD_MUSIC_BASIC_ID = 14;
    private static final int FIELD_UGC_GUID = 15;

    public PacketMusicGameSettleRsp(int musicBasicId, long musicShareId, boolean isNewRecord) {
        super(PacketOpcodes.MusicGameSettleRsp);
        this.setData(encode(0, musicBasicId, musicShareId, isNewRecord));
    }

    public PacketMusicGameSettleRsp(
            RetcodeOuterClass.Retcode errorCode, MusicGameSettleReqOuterClass.MusicGameSettleReq req) {
        super(PacketOpcodes.MusicGameSettleRsp);
        this.setData(encode(errorCode.getNumber(), req.getMusicBasicId(), req.getUgcGuid(), false));
    }

    private static byte[] encode(int retcode, int musicBasicId, long ugcGuid, boolean isNewRecord) {
        try {
            var bytes = new ByteArrayOutputStream();
            var out = CodedOutputStream.newInstance(bytes);
            if (retcode != 0) out.writeInt32(FIELD_RETCODE, retcode);
            if (isNewRecord) out.writeBool(FIELD_IS_NEW_RECORD, true);
            if (musicBasicId != 0) out.writeUInt32(FIELD_MUSIC_BASIC_ID, musicBasicId);
            if (ugcGuid != 0) out.writeUInt64(FIELD_UGC_GUID, ugcGuid);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            return new byte[0];
        }
    }
}
