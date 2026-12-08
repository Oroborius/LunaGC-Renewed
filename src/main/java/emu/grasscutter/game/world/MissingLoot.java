package emu.grasscutter.game.world;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.gadget.*;
import emu.grasscutter.game.inventory.MaterialType;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.*;
import emu.grasscutter.game.quest.QuestManager;
import emu.grasscutter.scripts.constants.ScriptGadgetState;
import emu.grasscutter.scripts.data.*;
import emu.grasscutter.net.proto.VisionTypeOuterClass.VisionType;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * With Seamless Co-Op on: one-time chests and Oculi the world's owner already has are there again while
 * a guest who misses them is around. Everyone sees them, and only those who miss them get the loot.
 * These are copies: the owner's scripts and saved groups know nothing of them.
 */
public final class MissingLoot {
    private static final long CHECK_MS = 2000;

    private final Scene scene;
    private final Set<EntityGadget> copies = ConcurrentHashMap.newKeySet();
    private final Set<Integer> checkedGroups = new HashSet<>();
    private Set<Integer> checkedPlayers = Set.of();
    private final AtomicBoolean running = new AtomicBoolean();
    private long nextCheck;

    MissingLoot(Scene scene) {
        this.scene = scene;
    }

    void onTick() {
        long now = System.currentTimeMillis();
        if (now < this.nextCheck || this.scene.getSceneType() != SceneType.SCENE_WORLD) return;
        this.nextCheck = now + CHECK_MS;
        if (this.copies.isEmpty() && this.getGuests().isEmpty()) {
            this.checkedPlayers = Set.of();
            return;
        }
        if (!this.running.compareAndSet(false, true)) return;
        QuestManager.eventExecutor.submit(
                () -> {
                    try {
                        this.check();
                    } catch (Exception e) {
                        Grasscutter.getLogger().error("Failed to check for loot that guests miss", e);
                    } finally {
                        this.running.set(false);
                    }
                });
    }

    private List<Player> getGuests() {
        var host = this.scene.getWorld().getHost();
        if (host == null || !host.getQuestManager().isCoopQuesting()) return List.of();
        return List.copyOf(this.scene.getPlayers()).stream().filter(p -> p != host).toList();
    }

    private void check() {
        var guests = this.getGuests();
        var uids = new HashSet<Integer>();
        guests.forEach(guest -> uids.add(guest.getUid()));
        boolean playersChanged = !uids.equals(this.checkedPlayers);
        if (playersChanged) {
            this.checkedPlayers = uids;
            this.checkedGroups.clear();
        }

        for (var copy : List.copyOf(this.copies)) {
            if (this.scene.getEntityById(copy.getId()) != copy) {
                this.copies.remove(copy);
            } else if (playersChanged && guests.stream().allMatch(copy::isCollectedBy)) {
                this.copies.remove(copy);
                this.scene.removeEntity(copy, VisionType.VisionType_VISION_REMOVE);
            }
        }
        if (guests.isEmpty()) return;

        var loaded = new HashSet<Integer>();
        for (var group : this.scene.getLoadedGroups()) {
            loaded.add(group.id);
            if (this.checkedGroups.contains(group.id) || group.dynamic_load || group.gadgets == null) continue;
            if (this.scene.getScriptManager().getGroupInstanceById(group.id) == null) continue;
            this.checkedGroups.add(group.id);
            this.checkGroup(group, guests);
        }
        this.checkedGroups.retainAll(loaded);
    }

    private void checkGroup(SceneGroup group, List<Player> guests) {
        var taken =
                group.gadgets.values().stream()
                        .filter(MissingLoot::isLoot)
                        .filter(g -> this.scene.getEntityByConfigId(g.config_id, group.id) == null)
                        .filter(g -> this.hasHostCollected(group.id, g.config_id))
                        .toList();
        if (taken.isEmpty()) return;

        var missing = new LinkedHashSet<SceneGadget>();
        for (var guest : guests) {
            var own = DatabaseHelper.loadGroupInstance(group.id, guest);
            taken.stream()
                    .filter(g -> !hasCollected(guest, own, this.scene.getId(), group.id, g.config_id))
                    .forEach(missing::add);
        }
        for (var gadget : missing) {
            var copy = this.scene.getScriptManager().createLootCopy(group, gadget);
            if (copy == null) continue;
            this.copies.add(copy);
            this.scene.addEntity(copy);
            Grasscutter.getLogger()
                    .info("[Coop] Loot {} of group {} is shown for guests who miss it", gadget.config_id, group.id);
        }
    }

    private boolean hasHostCollected(int groupId, int configId) {
        return this.scene.getScriptManager().isOneoffChestOpened(groupId, configId)
                || this.scene
                        .getWorld()
                        .getHost()
                        .getPlayerProgress()
                        .hasCollectedOculus(this.scene.getId() + ":" + groupId + ":" + configId);
    }

    /** Whether the player has this one-time loot, from Co-Op or from their own world. */
    public static boolean hasCollected(
            Player player, SceneGroupInstance own, int sceneId, int groupId, int configId) {
        var progress = player.getPlayerProgress();
        return progress.hasCollectedInCoop(sceneId, groupId, configId)
                || progress.hasCollectedOculus(sceneId + ":" + groupId + ":" + configId)
                || (own != null
                        && (own.getDeadEntities().contains(configId)
                                || Integer.valueOf(ScriptGadgetState.ChestOpened)
                                        .equals(own.getCachedGadgetStates().get(configId))));
    }

    private static boolean isLoot(SceneGadget gadget) {
        if (!gadget.isOneoff
                || gadget.boss_chest != null
                || GadgetShrineOfDepths.isShrineChest(gadget)) return false;
        var data = GameData.getGadgetDataMap().get(gadget.gadget_id);
        if (data == null) return false;
        if (data.getType() == EntityType.Chest) return gadget.drop_tag != null || gadget.chest_drop_id != 0;
        if ((!gadget.persistent && gadget.point_type == 0)
                || (data.getType() != EntityType.GatherObject && data.getType() != EntityType.GatherPoint)) return false;
        // Oculi and the like. Things picked up for a quest belong to that quest.
        var gather = GameData.getGatherDataMap().get(gadget.point_type);
        var item = gather == null ? null : GameData.getItemDataMap().get(gather.getItemId());
        return item != null
                && item.getMaterialType() != MaterialType.MATERIAL_QUEST;
    }
}
