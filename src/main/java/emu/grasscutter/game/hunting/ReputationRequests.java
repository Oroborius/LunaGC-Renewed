package emu.grasscutter.game.hunting;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.UnknownFieldSet;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.hunting.ReputationRequestData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.GameQuest;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.quest.enums.QuestCond;
import emu.grasscutter.game.quest.enums.QuestExec;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.net.proto.CityReputation.CityReputationRequestInfo;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static emu.grasscutter.net.proto.RetcodeOuterClass.Retcode.*;

public final class ReputationRequests {
    private static final int WEEKLY_LIMIT = 3;
    private static final Map<Integer, Integer> REQUEST_GROUPS = Map.of(1, 1, 2, 3, 3, 10, 4, 12, 5, 14);
    private static final Map<Integer, Integer> UNLOCK_QUESTS = Map.of(1, 39604, 2, 102510);

    private ReputationRequests() {}

    public static CityReputationRequestInfo board(Player player, int cityId, boolean levelUnlocked)
            throws IOException {
        boolean open = levelUnlocked && hasUnlockQuest(player, cityId);
        var info = CityReputationRequestInfo.newBuilder().setIsOpen(open);
        if (!open) {
            return info.build();
        }

        var week = HuntingManager.currentWeek();
        long weekStart = weekStart(week);
        var entries = UnknownFieldSet.Field.newBuilder();
        for (var offer : offers(cityId, week)) {
            var quest = player.getQuestManager().getQuestById(offer.getQuestId());
            var bytes = new ByteArrayOutputStream(12);
            var out = CodedOutputStream.newInstance(bytes);
            if (quest != null && quest.getAcceptTime() >= weekStart) {
                out.writeUInt32(12, quest.getSubQuestId());
                if (quest.getState() == QuestState.QUEST_STATE_FINISHED) {
                    out.writeBool(3, true);
                }
            }
            out.writeUInt32(11, offer.getId());
            out.flush();
            entries.addLengthDelimited(ByteString.copyFrom(bytes.toByteArray()));
        }
        return info.mergeUnknownFields(UnknownFieldSet.newBuilder().addField(11, entries.build()).build()).build();
    }

    public static int accept(Player player, int cityId, int requestId) {
        synchronized (player) {
            if (CityReputation.forPlayer(player, cityId).level() < 2 || !hasUnlockQuest(player, cityId)) {
                return RET_CITY_REPUTATION_NOT_OPEN_VALUE;
            }

            var week = HuntingManager.currentWeek();
            var offer = offers(cityId, week).stream().filter(row -> row.getId() == requestId).findFirst();
            if (offer.isEmpty()) {
                return RET_CITY_REPUTATION_NOT_ACCEPT_REQUEST_VALUE;
            }
            int questId = offer.get().getQuestId();
            var quest = player.getQuestManager().getQuestById(questId);
            long weekStart = weekStart(week);
            if (quest != null && quest.getAcceptTime() >= weekStart) {
                return RET_SUCC_VALUE;
            }
            if (weeklyAcceptedCount(player, weekStart) >= WEEKLY_LIMIT) {
                return RET_CITY_REPUTATION_ACCEPT_REQUEST_LIMIT_VALUE;
            }

            if (quest != null) {
                resetRequest(quest);
            }
            return player.getQuestManager().addQuest(questId) == null ? RET_FAIL_VALUE : RET_SUCC_VALUE;
        }
    }

    public static int cancel(Player player, int cityId, int requestId) {
        synchronized (player) {
            var week = HuntingManager.currentWeek();
            var offer = offers(cityId, week).stream().filter(row -> row.getId() == requestId).findFirst();
            if (offer.isEmpty()) {
                return RET_CITY_REPUTATION_NOT_ACCEPT_REQUEST_VALUE;
            }
            var quest = player.getQuestManager().getQuestById(offer.get().getQuestId());
            if (quest == null) {
                return RET_CITY_REPUTATION_NOT_ACCEPT_REQUEST_VALUE;
            }
            synchronized (quest) {
                if (quest.getAcceptTime() < weekStart(week)
                        || quest.getState() != QuestState.QUEST_STATE_UNFINISHED) {
                    return RET_CITY_REPUTATION_NOT_ACCEPT_REQUEST_VALUE;
                }
                resetRequest(quest);
            }
            return RET_SUCC_VALUE;
        }
    }

    private static void resetRequest(GameQuest quest) {
        quest.clearProgress(true);
        var player = quest.getOwner();
        for (var exec : quest.getQuestData().getBeginExec()) {
            if (exec.getType() == QuestExec.QUEST_EXEC_ACTIVE_ITEM_GIVING) {
                int givingId = Integer.parseInt(exec.getParam()[0]);
                if (player.getPlayerProgress().getItemGivings().containsKey(givingId)) {
                    player.getQuestManager().removeGivingItemAction(givingId);
                }
            }
        }
    }

    public static void rewardCompletion(GameQuest quest) {
        if (quest.getAcceptTime() == 0 || quest.getQuestData().getAcceptCond().stream()
                .noneMatch(cond -> cond.getType() == QuestCond.QUEST_COND_CITY_REPUTATION_REQUEST)) {
            return;
        }
        var player = quest.getOwner();
        for (var entry : REQUEST_GROUPS.entrySet()) {
            var offer = GameData.getReputationRequestDataMap().values().stream()
                    .filter(row -> row.getGroupId() == entry.getValue()
                            && row.getQuestId() == quest.getSubQuestId())
                    .findFirst().orElse(null);
            if (offer == null) {
                continue;
            }
            var city = GameData.getReputationCityDataMap().get(entry.getKey());
            var reward = GameData.getRewardDataMap().get(offer.getRewardId());
            if (city == null || reward == null) {
                return;
            }

            for (var item : reward.getRewardItemList()) {
                if (item.getId() > 0 && item.getCount() > 0) {
                    int count = item.getCount();
                    // Older reward tables contain the original 40 EXP per request.
                    if (item.getId() == city.getVirtualItemId() && count == 40) {
                        count = 80;
                    }
                    player.getInventory().addItem(item.getId(), count, ActionReason.QuestReward);
                }
            }
            player.save();
            return;
        }
    }

    public static int weeklyAcceptedCount(Player player) {
        return weeklyAcceptedCount(player, weekStart(HuntingManager.currentWeek()));
    }

    private static int weeklyAcceptedCount(Player player, long weekStart) {
        return (int) GameData.getReputationRequestDataMap().values().stream()
                .filter(row -> REQUEST_GROUPS.containsValue(row.getGroupId()))
                .map(ReputationRequestData::getQuestId).distinct()
                .map(player.getQuestManager()::getQuestById)
                .filter(quest -> quest != null && quest.getAcceptTime() >= weekStart)
                .count();
    }

    private static boolean hasUnlockQuest(Player player, int cityId) {
        Integer questId = UNLOCK_QUESTS.get(cityId);
        if (questId == null) {
            return true;
        }
        var quest = player.getQuestManager().getQuestById(questId);
        return quest != null && quest.getState() == QuestState.QUEST_STATE_FINISHED;
    }

    private static long weekStart(LocalDate week) {
        return week.atTime(HuntingManager.WEEKLY_RESET_TIME).atZone(ZoneId.systemDefault()).toEpochSecond();
    }

    private static List<ReputationRequestData> offers(int cityId, LocalDate week) {
        int group = REQUEST_GROUPS.getOrDefault(cityId, 0);
        var pool = GameData.getReputationRequestDataMap().values().stream()
                .filter(row -> row.getGroupId() == group)
                .filter(row -> GameData.getQuestDataMap().containsKey(row.getQuestId()))
                .sorted(Comparator.comparingInt(ReputationRequestData::getId))
                .toList();
        if (pool.isEmpty()) {
            return List.of();
        }
        var selected = new ArrayList<ReputationRequestData>(WEEKLY_LIMIT);
        var selectedNpcs = new HashSet<Integer>();
        int first = Math.floorMod(week.toEpochDay() / 7, pool.size());
        for (int offset = 0; offset < pool.size() && selected.size() < WEEKLY_LIMIT; offset++) {
            var offer = pool.get((first + offset) % pool.size());
            if (selectedNpcs.add(offer.getNpcId())) {
                selected.add(offer);
            }
        }
        return selected;
    }
}
