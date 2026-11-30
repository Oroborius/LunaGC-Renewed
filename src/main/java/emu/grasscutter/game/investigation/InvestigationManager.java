package emu.grasscutter.game.investigation;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.PointData;
import emu.grasscutter.data.excels.*;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.player.*;
import emu.grasscutter.game.inventory.ItemType;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.props.EntityType;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.net.proto.InvestigationOuterClass.Investigation;
import emu.grasscutter.net.proto.InvestigationTargetOuterClass.InvestigationTarget;
import emu.grasscutter.net.proto.PlayerInvestigationTargetNotifyOuterClass.PlayerInvestigationTargetNotify;
import emu.grasscutter.server.packet.send.*;
import java.util.*;
import java.util.stream.StreamSupport;
import emu.grasscutter.game.props.WatcherTriggerType;
import static emu.grasscutter.config.Configuration.GAME_OPTIONS;

public class InvestigationManager extends BasePlayerManager {

    public InvestigationManager(Player player) {
        super(player);
    }

    /** Handbook chapters the client has been told about, with their last sent state. */
    private final Map<Integer, Investigation> sentInvestigations = new HashMap<>();
    private final Map<Integer, InvestigationTarget> sentTargets = new HashMap<>();

    /** Target triggers whose progress follows the player's current state. */
    private static final Set<String> STATE_TRIGGERS =
            Set.of(
                    "TRIGGER_FINISH_CHAPTER",
                    "TRIGGER_FINISH_QUEST_OR",
                    "TRIGGER_UNLOCK_AREA",
                    "TRIGGER_UNLOCK_TRANS_POINT",
                    "TRIGGER_FINISH_DUNGEON",
                    "TRIGGER_AVATAR_UPGRADE",
                    "TRIGGER_AVATAR_PROMOTE",
                    "TRIGGER_AVATAR_PROMOTE_EXCLUDING_PLAYER",
                    "TRIGGER_WEAPON_UPGRADE",
                    "TRIGGER_SPECIFIED_WEAPON_UPGRADE",
                    "TRIGGER_WEAPON_PROMOTE",
                    "TRIGGER_WEAR_RELIQUARY",
                    "TRIGGER_RELIQUARY_UPGRADE",
                    "TRIGGER_RELIQUARY_UPGRADE_EQUAL_RANK_LEVEL",
                    "TRIGGER_CITY_LEVEL_UP");

    private static final int ADVENTURE_HANDBOOK_OPEN_STATE = 1100;

    /** Open states that chapters name as their unlock requirement. */
    private static final Map<String, Integer> CHAPTER_OPEN_STATES =
            Map.of(
                    "OPEN_ADVENTURE_MANUAL_CITY_MENGDE", 1101,
                    "OPEN_ADVENTURE_MANUAL_CITY_LIYUE", 1102,
                    "OPEN_STATE_HOME", 1500,
                    "OPEN_ADVENTURE_MANUAL_EDUCATION", 2801);

    public void onPlayerLogin() {
        this.sentInvestigations.clear();
        this.sentTargets.clear();
        this.refresh();
    }

    /**
     * Recomputes every open chapter and sends what changed. A chapter opens once the handbook is
     * unlocked, the player has the chapter's Adventure Rank (and open state), and the previous
     * chapter of the same series has been completed and its reward claimed.
     */
    public synchronized void refresh() {
        var player = this.getPlayer();
        if (player.getSession() == null) return;

        var open = this.computeOpenChapters();
        var targetsByChapter = new HashMap<Integer, List<InvestigationTargetData>>();
        for (var data : GameData.getInvestigationTargetDataMap().values()) {
            if (data.isDisuse() || !open.contains(data.getInvestigationId())) continue;
            targetsByChapter.computeIfAbsent(data.getInvestigationId(), k -> new ArrayList<>()).add(data);
        }

        var investigations = new ArrayList<Investigation>();
        var targets = new ArrayList<InvestigationTarget>();
        for (int chapterId : open) {
            var chapterTargets = targetsByChapter.getOrDefault(chapterId, List.of());
            int completed = 0;
            for (var data : chapterTargets) {
                var target = this.updateTarget(data);
                if (target.getState() != InvestigationTarget.State.State_IN_PROGRESS_VALUE) completed++;
                targets.add(target.toProto());
            }

            var investigation =
                    player.getInvestigations().computeIfAbsent(chapterId, ignored -> new PlayerInvestigation());
            investigation.setId(chapterId);
            int total = Math.max(1, chapterTargets.size());
            investigation.setTotalProgress(total);
            if (investigation.getState() == Investigation.State.State_REWARD_TAKEN_VALUE) {
                investigation.setProgress(total);
            } else {
                investigation.setProgress(Math.min(total, completed));
                investigation.setState(
                        completed >= total
                                ? Investigation.State.State_COMPLETE_VALUE
                                : Investigation.State.State_IN_PROGRESS_VALUE);
            }
            investigations.add(investigation.toProto());
        }

        boolean chaptersChanged = !this.sentInvestigations.keySet().equals(open);
        if (chaptersChanged) {
            // New chapters opened (or this is the login sync): send the full handbook state.
            var targetNotify =
                    PlayerInvestigationTargetNotify.newBuilder().addAllInvestigationTargetList(targets).build();
            player.sendPacket(new PacketPlayerInvestigationAllInfoNotify(investigations, targetNotify));
            player.sendPacket(new PacketPlayerInvestigationNotify(investigations));
            player.sendPacket(new PacketPlayerInvestigationTargetNotify(targets));
        } else {
            var changedInvestigations =
                    investigations.stream().filter(i -> !i.equals(this.sentInvestigations.get(i.getId()))).toList();
            var changedTargets =
                    targets.stream().filter(t -> !t.equals(this.sentTargets.get(t.getQuestId()))).toList();
            if (!changedTargets.isEmpty()) player.sendPacket(new PacketPlayerInvestigationTargetNotify(changedTargets));
            if (!changedInvestigations.isEmpty()) {
                player.sendPacket(new PacketPlayerInvestigationNotify(changedInvestigations));
            }
        }

        this.sentInvestigations.clear();
        investigations.forEach(i -> this.sentInvestigations.put(i.getId(), i));
        this.sentTargets.clear();
        targets.forEach(t -> this.sentTargets.put(t.getQuestId(), t));
    }

    /** Chapters currently available to the player, in id order. */
    private Set<Integer> computeOpenChapters() {
        var player = this.getPlayer();
        var open = new TreeSet<Integer>();
        if (GAME_OPTIONS.questing.enabled
                && player.getProgressManager().getOpenState(ADVENTURE_HANDBOOK_OPEN_STATE) <= 0) {
            return open;
        }

        var all = new TreeMap<Integer, InvestigationData>();
        GameData.getInvestigationDataMap().values().forEach(d -> all.put(d.getId(), d));

        // Chapters reached through another chapter's follow-up list.
        var predecessor = new HashMap<Integer, Integer>();
        for (var data : all.values()) {
            if (data.getNextInvestigationIdList() == null) continue;
            for (int next : data.getNextInvestigationIdList()) predecessor.put(next, data.getId());
        }

        // Chapters of a series without follow-up lists open in order.
        var previousInSeries = new HashMap<Integer, Integer>();
        var lastOfSeries = new HashMap<String, Integer>();
        for (var data : all.values()) {
            if (predecessor.containsKey(data.getId())) continue;
            boolean chained = data.getNextInvestigationIdList() != null && !data.getNextInvestigationIdList().isEmpty();
            if (chained) continue;
            var series = data.getInvestigationType() + "/" + data.getCityId();
            var previous = lastOfSeries.put(series, data.getId());
            if (previous != null) previousInSeries.put(data.getId(), previous);
        }

        for (var data : all.values()) {
            if (data.getUnlockLevel() > player.getLevel()) continue;
            if (!this.isOpenStateMet(data.getUnlockOpenStateType())) continue;
            var before = predecessor.getOrDefault(data.getId(), previousInSeries.get(data.getId()));
            if (before != null && !this.isRewardTaken(before)) continue;
            open.add(data.getId());
        }
        return open;
    }

    private boolean isRewardTaken(int investigationId) {
        var investigation = this.getPlayer().getInvestigations().get(investigationId);
        return investigation != null && investigation.getState() == Investigation.State.State_REWARD_TAKEN_VALUE;
    }

    private boolean isOpenStateMet(String openStateName) {
        if (openStateName == null || openStateName.isEmpty() || "OPEN_STATE_NONE".equals(openStateName)) return true;
        int id = CHAPTER_OPEN_STATES.getOrDefault(openStateName, 0);
        if (id <= 0) return true;
        var data = GameData.getOpenStateDataMap().get(id);
        if (data != null && data.isDefaultState()) return true;
        return this.getPlayer().getProgressManager().getOpenState(id) > 0;
    }

    private PlayerInvestigationTarget updateTarget(InvestigationTargetData data) {
        var target =
                this.getPlayer().getInvestigationTargets().computeIfAbsent(data.getId(), ignored -> new PlayerInvestigationTarget());
        target.setTargetId(data.getId());
        target.setInvestigationId(data.getInvestigationId());
        target.setQuestId(data.getQuestId());
        int total = Math.max(1, data.getProgress());
        target.setTotalProgress(total);
        if (target.getState() == InvestigationTarget.State.State_REWARD_TAKEN_VALUE) {
            target.setProgress(total);
            return target;
        }
        int progress =
                isStateTrigger(data)
                        ? Math.min(total, this.getProgress(data, total))
                        : Math.min(total, target.getProgress());
        target.setProgress(progress);
        target.setState(
                progress >= total
                        ? InvestigationTarget.State.State_COMPLETE_VALUE
                        : InvestigationTarget.State.State_IN_PROGRESS_VALUE);
        return target;
    }

    private static boolean isStateTrigger(InvestigationTargetData data) {
        var trigger = data.getTriggerConfig();
        return trigger != null && STATE_TRIGGERS.contains(trigger.getTriggerType());
    }

    /** Count events even before the handbook or the target's chapter is available. */
    public synchronized void onEvent(WatcherTriggerType type, int param, int count, int areaId) {
        boolean changed = false;
        boolean openTargetChanged = false;
        for (var data : GameData.getInvestigationTargetDataMap().values()) {
            if (data.isDisuse()) continue;
            var trigger = data.getTriggerConfig();
            if (trigger == null || !type.name().equals(trigger.getTriggerType()) || isStateTrigger(data)) continue;
            if (!eventMatches(type, trigger, param)) continue;
            var target = this.getPlayer().getInvestigationTargets()
                    .computeIfAbsent(data.getId(), ignored -> new PlayerInvestigationTarget());
            int total = Math.max(1, data.getProgress());
            if (target.getState() == InvestigationTarget.State.State_REWARD_TAKEN_VALUE
                    || target.getProgress() >= total) continue;
            target.setProgress((int) Math.min(total, (long) target.getProgress() + count));
            changed = true;
            openTargetChanged |= this.sentInvestigations.containsKey(data.getInvestigationId());
        }
        if (openTargetChanged) this.refresh();
        if (changed) this.getPlayer().save();
    }

    private static boolean eventMatches(
            WatcherTriggerType type, InvestigationTargetData.TriggerConfig trigger, int param) {
        if (type == WatcherTriggerType.TRIGGER_DO_COOK) return true;
        var ids = new ArrayList<Integer>();
        for (var part : trigger.param(0).split("[;,]")) {
            try {
                if (!part.isBlank()) ids.add(Integer.parseInt(part.trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return ids.isEmpty() || ids.contains(param);
    }

    private int getProgress(InvestigationTargetData data, int total) {
        var trigger = data.getTriggerConfig();
        if (trigger == null || trigger.getTriggerType() == null) return 0;
        var player = this.getPlayer();
        var avatars = player.getAvatars().getAvatars().values();
        return switch (trigger.getTriggerType()) {
            case "TRIGGER_FINISH_CHAPTER" -> {
                var chapter = GameData.getChapterDataMap().get(trigger.intParam(0));
                yield chapter != null && isQuestFinished(chapter.getEndQuestId()) ? total : 0;
            }
            case "TRIGGER_FINISH_QUEST_OR" -> Arrays.stream(trigger.param(0).split(";"))
                    .filter(value -> !value.isBlank()).mapToInt(Integer::parseInt)
                    .anyMatch(this::isQuestFinished) ? total : 0;
            case "TRIGGER_UNLOCK_AREA" -> player.getUnlockedSceneAreas().values().stream()
                    .anyMatch(areas -> areas.contains(trigger.intParam(0))) ? total : 0;
            case "TRIGGER_UNLOCK_TRANS_POINT" -> (int) player.getUnlockedScenePoints().entrySet().stream()
                    .flatMap(entry -> entry.getValue().stream()
                            .map(point -> GameData.getScenePointEntryById(entry.getKey(), point)))
                    .filter(Objects::nonNull)
                    .filter(entry -> isTeleportWaypoint(entry.getPointData()))
                    .count();
            case "TRIGGER_FINISH_DUNGEON" -> (int) Arrays.stream(trigger.param(0).split(";"))
                    .filter(value -> !value.isBlank()).mapToInt(Integer::parseInt).distinct()
                    .filter(player.getPlayerProgress().getCompletedDungeons()::contains).count();
            case "TRIGGER_AVATAR_UPGRADE" -> (int) avatars.stream()
                    .filter(avatar -> avatar.getLevel() >= trigger.intParam(0)).count();
            case "TRIGGER_AVATAR_PROMOTE" -> (int) avatars.stream()
                    .filter(avatar -> avatar.getPromoteLevel() >= trigger.intParam(0)).count();
            case "TRIGGER_AVATAR_PROMOTE_EXCLUDING_PLAYER" -> avatars.stream()
                    .filter(avatar -> !avatar.isMainCharacter())
                    .filter(avatar -> avatar.getPromoteLevel() >= trigger.intParam(0))
                    .anyMatch(avatar -> avatar.getSkillDepot() != null
                            && avatar.getSkillDepot().getElementType() != null
                            && avatar.getSkillDepot().getElementType().getValue() == trigger.intParam(1)) ? total : 0;
            case "TRIGGER_WEAR_RELIQUARY" -> avatars.stream()
                    .anyMatch(avatar -> avatar.getEquips().values().stream()
                            .filter(item -> item.getItemType() == ItemType.ITEM_RELIQUARY).count()
                            >= Math.max(1, trigger.intParam(0))) ? total : 0;
            case "TRIGGER_CITY_LEVEL_UP" -> {
                var city = player.getCityInfoData() == null ? null : player.getCityInfoData().get(trigger.intParam(0));
                yield city != null && city.getLevel() >= trigger.intParam(1) ? total : 0;
            }
            case "TRIGGER_WEAPON_UPGRADE", "TRIGGER_SPECIFIED_WEAPON_UPGRADE", "TRIGGER_WEAPON_PROMOTE",
                    "TRIGGER_RELIQUARY_UPGRADE",
                    "TRIGGER_RELIQUARY_UPGRADE_EQUAL_RANK_LEVEL" -> (int)
                    StreamSupport.stream(player.getInventory().spliterator(), false)
                            .filter(item -> meetsEquipmentGoal(item, trigger)).count();
            default -> 0;
        };
    }

    private boolean isTeleportWaypoint(PointData point) {
        if ("SceneTransPoint".equals(point.getType())) return true;
        var gadget = GameData.getGadgetDataMap().get(point.getGadgetId());
        return gadget != null && gadget.getType() == EntityType.TransPointSecond;
    }

    private boolean isQuestFinished(int questId) {
        var quest = this.getPlayer().getQuestManager().getQuestById(questId);
        return quest != null && quest.getState() == QuestState.QUEST_STATE_FINISHED;
    }

    private boolean meetsEquipmentGoal(GameItem item, InvestigationTargetData.TriggerConfig trigger) {
        if (item.getItemType() == ItemType.ITEM_WEAPON) {
            return switch (trigger.getTriggerType()) {
                case "TRIGGER_WEAPON_UPGRADE" -> item.getLevel() >= trigger.intParam(0);
                case "TRIGGER_SPECIFIED_WEAPON_UPGRADE" ->
                        item.getItemId() == trigger.intParam(0) && item.getLevel() >= trigger.intParam(1);
                case "TRIGGER_WEAPON_PROMOTE" -> item.getPromoteLevel() >= trigger.intParam(0);
                default -> false;
            };
        }
        if (item.getItemType() != ItemType.ITEM_RELIQUARY) return false;
        int rank = item.getItemData().getRankLevel();
        return switch (trigger.getTriggerType()) {
            case "TRIGGER_RELIQUARY_UPGRADE" ->
                    item.getLevel() >= trigger.intParam(0) && rank >= trigger.intParam(1);
            case "TRIGGER_RELIQUARY_UPGRADE_EQUAL_RANK_LEVEL" ->
                    item.getLevel() >= trigger.intParam(0) && rank == trigger.intParam(1);
            default -> false;
        };
    }

    public synchronized boolean takeInvestigationReward(int investigationId) {
        var investigation = this.getPlayer().getInvestigations().get(investigationId);
        if (investigation == null) {
            Grasscutter.getLogger().warn("Player {} tried to take unknown investigation reward {}",
                    this.getPlayer().getUid(), investigationId);
            return false;
        }

        if (investigation.getState() != Investigation.State.State_COMPLETE_VALUE) {
            return false;
        }

        investigation.setState(Investigation.State.State_REWARD_TAKEN_VALUE);

        var data = GameData.getInvestigationDataMap().get(investigationId);
        if (data != null && data.getRewardId() > 0) {
            grantReward(data.getRewardId(), ActionReason.InvestigationReward);
        }

        this.getPlayer().save();
        // Claiming a chapter opens the next one.
        this.refresh();
        return true;
    }

    public synchronized boolean takeInvestigationTargetReward(int targetId) {
        var target = this.getPlayer().getInvestigationTargets().get(targetId);
        if (target == null) {
            target = this.getPlayer().getInvestigationTargets().values().stream()
                    .filter(t -> t.getQuestId() == targetId || t.getTargetId() == targetId)
                    .findFirst()
                    .orElse(null);
        }

        if (target == null) {
            Grasscutter.getLogger().warn("Player {} tried to take unknown investigation target reward {}",
                    this.getPlayer().getUid(), targetId);
            return false;
        }

        if (target.getState() != InvestigationTarget.State.State_COMPLETE_VALUE) {
            return false;
        }

        target.setState(InvestigationTarget.State.State_REWARD_TAKEN_VALUE);

        var targetData = GameData.getInvestigationTargetDataMap().get(target.getTargetId());
        if (targetData != null && targetData.getRewardId() > 0) {
            grantReward(targetData.getRewardId(), ActionReason.InvestigationTargetReward);
        }

        this.getPlayer().save();
        this.refresh();
        return true;
    }

    private void grantReward(int rewardId, ActionReason reason) {
        var rewardData = GameData.getRewardDataMap().get(rewardId);
        if (rewardData != null && rewardData.getRewardItemList() != null) {
            List<GameItem> items = new ArrayList<>();
            for (var param : rewardData.getRewardItemList()) {
                var itemData = GameData.getItemDataMap().get(param.getId());
                if (itemData != null && param.getCount() > 0) {
                    items.add(new GameItem(itemData, param.getCount()));
                }
            }
            if (!items.isEmpty()) {
                this.getPlayer().getInventory().addItems(items, reason);
            }
        }
    }
}
