package emu.grasscutter.game.player;

import dev.morphia.annotations.*;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.quest.*;
import emu.grasscutter.game.quest.enums.QuestContent;
import it.unimi.dsi.fastutil.ints.*;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.*;

/** Tracks progress the player made in the world, like obtained items, seen characters and more */
@Getter
@Entity
public class PlayerProgress {
    @Setter @Transient private Player player;
    private Map<Integer, ItemEntry> itemHistory;
    private Set<String> collectedOculi = ConcurrentHashMap.newKeySet();

    public boolean hasCollectedOculus(String key) {
        return collectedOculi.contains(key);
    }

    public void markOculusCollected(String key) {
        collectedOculi.add(key);
    }

    /**
     * One-time loot stored by scene:group:config when the player's script group does not record it,
     * including rewards from Co-Op and chests from the static spawn list.
     */
    private Set<String> collectedInCoop = ConcurrentHashMap.newKeySet();

    public boolean hasCollectedInCoop(int sceneId, int groupId, int configId) {
        return !collectedInCoop.isEmpty()
                && collectedInCoop.contains(sceneId + ":" + groupId + ":" + configId);
    }

    public void markCollectedInCoop(int sceneId, int groupId, int configId) {
        collectedInCoop.add(sceneId + ":" + groupId + ":" + configId);
    }

    /*
     * A list of dungeon IDs which have been completed.
     * This only applies to one-time dungeons.
     */
    private IntArrayList completedDungeons;

    // Adapted from AstaPS (MeChen618/AstaPS, GPL-3.0), commit 0dd205b8
    // Replace the snapshot so an asynchronous player save can iterate it safely.
    @Getter(AccessLevel.NONE)
    private volatile Map<Integer, DungeonExitPoint> questDungeonExits = Map.of();

    // Adapted from AstaPS (MeChen618/AstaPS, GPL-3.0), commit eb71bbf4
    // A fresh save uses every map layer the server advertises unless a quest locks it.
    @Getter(AccessLevel.NONE)
    private volatile Set<Integer> lockedMapLayerIds = Set.of();

    // keep track of EXEC_ADD_QUEST_PROGRESS count, will be used in CONTENT_ADD_QUEST_PROGRESS
    // not sure where to put this, this should be saved to DB but not to individual quest, since
    // it will be hard to loop and compare
    private Map<String, Integer> questProgressCountMap;

    private Map<Integer, ItemGiveRecord> itemGivings;
    private Map<Integer, BargainRecord> bargains;

    public PlayerProgress() {
        this.questProgressCountMap = new ConcurrentHashMap<>();
        this.completedDungeons = new IntArrayList();
        this.itemHistory = new Int2ObjectOpenHashMap<>();
        this.itemGivings = new Int2ObjectOpenHashMap<>();
        this.bargains = new Int2ObjectOpenHashMap<>();
    }

    /**
     * Marks a dungeon as completed. Triggers the quest event.
     *
     * @param dungeonId The dungeon which was completed.
     */
    public void markDungeonAsComplete(int dungeonId) {
        if (this.getCompletedDungeons().contains(dungeonId)) return;

        // Mark the dungeon as completed.
        this.getCompletedDungeons().add(dungeonId);
        // Trigger the completion event.
        if (this.getPlayer() != null) {
            this.getPlayer()
                    .getQuestManager()
                    .queueEvent(QuestContent.QUEST_CONTENT_FINISH_DUNGEON, dungeonId);
        } else {
            Grasscutter.getLogger()
                    .warn("Unable to execute 'QUEST_CONTENT_FINISH_DUNGEON'. The player is null.");
        }

        Grasscutter.getLogger()
                .debug("Dungeon {} has been marked complete for {}.", dungeonId, this.getPlayer().getUid());
    }

    public DungeonExitPoint getQuestDungeonExit(int dungeonId) {
        var exits = this.questDungeonExits;
        return exits == null ? null : exits.get(dungeonId);
    }

    public synchronized boolean setQuestDungeonExit(int dungeonId, int sceneId, int pointId) {
        var exits = this.questDungeonExits;
        var previous = exits == null ? null : exits.get(dungeonId);
        if (previous != null && previous.sceneId == sceneId && previous.pointId == pointId) {
            return false;
        }

        var updated = exits == null ? new HashMap<Integer, DungeonExitPoint>() : new HashMap<>(exits);
        updated.put(dungeonId, new DungeonExitPoint(sceneId, pointId));
        this.questDungeonExits = updated;
        return true;
    }

    public Set<Integer> getLockedMapLayerIds() {
        var locked = this.lockedMapLayerIds;
        return locked == null ? Set.of() : Set.copyOf(locked);
    }

    /** The map layers the player sees unlocked: all of this version's, less the ones a quest locked. */
    public Set<Integer> unlockedMapLayerIds() {
        var locked = this.getLockedMapLayerIds();
        return emu.grasscutter.data.GameData.getMapLayerDataMap().keySet().stream()
                .filter(id -> !locked.contains(id))
                .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
    }

    synchronized boolean setMapLayersUnlocked(Set<Integer> layerIds, boolean unlocked) {
        var updated = new HashSet<>(this.getLockedMapLayerIds());
        boolean changed = unlocked ? updated.removeAll(layerIds) : updated.addAll(layerIds);
        if (changed) this.lockedMapLayerIds = Set.copyOf(updated);
        return changed;
    }

    public boolean hasPlayerObtainedItemHistorically(int itemId) {
        return itemHistory.containsKey(itemId);
    }

    public int addToItemHistory(int itemId, int count) {
        val itemEntry = itemHistory.computeIfAbsent(itemId, (key) -> new ItemEntry(itemId));
        return itemEntry.addToObtainedCount(count);
    }

    public int getCurrentProgress(String progressId) {
        return questProgressCountMap.getOrDefault(progressId, -1);
    }

    public int addToCurrentProgress(String progressId, int count) {
        return questProgressCountMap.merge(progressId, count, Integer::sum);
    }

    public int resetCurrentProgress(String progressId) {
        return questProgressCountMap.merge(progressId, 0, Integer::min);
    }

    // Adapted from AstaPS (MeChen618/AstaPS, GPL-3.0), commit 0dd205b8
    @Entity(useDiscriminator = false)
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class DungeonExitPoint {
        private int sceneId;
        private int pointId;
    }

    @Entity
    @NoArgsConstructor
    public static class ItemEntry {
        @Getter private int itemId;
        @Getter @Setter private int obtainedCount;

        ItemEntry(int itemId) {
            this.itemId = itemId;
        }

        int addToObtainedCount(int amount) {
            this.obtainedCount += amount;
            return this.obtainedCount;
        }
    }
}
