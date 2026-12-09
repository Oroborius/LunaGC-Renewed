package emu.grasscutter.game.quest;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.DataLoader;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.quest.enums.QuestState;
import java.util.List;

/**
 * Quest items that the client scripts hand out in a scene, but that no quest data lists. The file
 * {@code QuestItemGrants.json} names a step and the items given when it finishes. They are paid
 * through {@code gainItems}, the same way as every other step reward.
 */
public final class QuestItemGrants {
    private static List<Entry> entries = List.of();

    private static final class Entry {
        int subId;
        List<ItemParamData> items = List.of();

        /** Repair on login only while none of these steps has finished. */
        List<Integer> repairWhileUnfinished = List.of();
    }

    /** Puts the listed items on their steps. Runs after the quest data is loaded. */
    public static void load() {
        try {
            entries = DataLoader.loadList("QuestItemGrants.json", Entry.class);
        } catch (Exception e) {
            Grasscutter.getLogger().error("Unable to load QuestItemGrants.json", e);
            return;
        }
        for (var entry : entries) {
            var step = GameData.getQuestDataMap().get(entry.subId);
            if (step == null) {
                Grasscutter.getLogger().warn("QuestItemGrants: unknown quest step {}", entry.subId);
                continue;
            }
            var gains = new java.util.ArrayList<>(step.getGainItems());
            entry.items.stream()
                    .filter(item -> gains.stream().noneMatch(g -> g.getId() == item.getId()))
                    .forEach(gains::add);
            step.setGainItems(gains);
        }
    }

    /**
     * Players who passed the step before this list existed never received the items. Give them
     * once, but only while the quest has not moved on: the step is finished, its quest is still
     * running, the player holds none of the item, and none of the listed later steps has finished
     * (so the items cannot have been spent).
     */
    public static void repair(Player player) {
        var questManager = player.getQuestManager();
        for (var entry : entries) {
            var step = GameData.getQuestDataMap().get(entry.subId);
            if (step == null || entry.repairWhileUnfinished.isEmpty()) continue;
            var mainQuest = questManager.getMainQuestById(step.getMainId());
            if (mainQuest == null || mainQuest.isFinished()) continue;
            if (!isFinished(questManager.getQuestById(entry.subId))) continue;
            if (entry.repairWhileUnfinished.stream()
                    .anyMatch(id -> isFinished(questManager.getQuestById(id)))) continue;

            for (var item : entry.items) {
                if (player.getInventory().getItemCountById(item.getId()) > 0) continue;
                player.getInventory().addItem(item, ActionReason.QuestItem);
                Grasscutter.getLogger()
                        .info("Quest {}: gave {} x{} that was never granted.", entry.subId, item.getId(), item.getCount());
            }
        }
    }

    private static boolean isFinished(GameQuest quest) {
        return quest != null && quest.getState() == QuestState.QUEST_STATE_FINISHED;
    }
}
