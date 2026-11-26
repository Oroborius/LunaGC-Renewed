package emu.grasscutter.server.packet.recv;

import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.net.packet.Opcodes;
import emu.grasscutter.net.packet.PacketHandler;
import emu.grasscutter.net.packet.PacketOpcodes;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.net.proto._TakeDailyTaskScoreRewardReqOuterClass._TakeDailyTaskScoreRewardReq;
import emu.grasscutter.server.game.GameSession;
import emu.grasscutter.server.packet.send.PacketTakeDailyTaskScoreRewardRsp;
import java.util.List;

@Opcodes(PacketOpcodes._TakeDailyTaskScoreRewardReq)
public class HandlerTakeDailyTaskScoreRewardReq extends PacketHandler {
    @Override
    public void handle(GameSession session, byte[] header, byte[] payload) throws Exception {
        _TakeDailyTaskScoreRewardReq req = _TakeDailyTaskScoreRewardReq.parseFrom(payload);

        var player = session.getPlayer();

        player.loadDailyTaskManager();

        var manager = player.getDailyTaskManager();

        List<GameItem> items = List.of();
        int retcode;
        synchronized (manager) {
            if (manager.isScoreRewardTaken()) {
                retcode = Retcode.RET_DAILY_TAKS_HAS_TAKEN_VALUE;
            } else if (manager.getFinishedCount() < 4) {
                retcode = Retcode.RET_DAILY_TASK_NOT_FINISH_VALUE;
            } else {
                items = manager.claimScoreReward();
                retcode = items.isEmpty() ? Retcode.RET_FAIL_VALUE : Retcode.RET_SUCC_VALUE;
            }
        }
        session.send(new PacketTakeDailyTaskScoreRewardRsp(req.getIsClaimDailyAttendance(), items, retcode));
    }
}
