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

public class InvestigationManager extends BasePlayerManager {

    public InvestigationManager(Player player) {
        super(player);
    }

    public void onPlayerLogin() {
        initInvestigations();

        var targetsProto =
                this.getPlayer().getInvestigationTargets().values().stream()
                        .map(PlayerInvestigationTarget::toProto)
                        .toList();

        var targetNotify =
                PlayerInvestigationTargetNotify.newBuilder()
                        .addAllInvestigationTargetList(targetsProto)
                        .build();

        var investigationsProto =
                this.getPlayer().getInvestigations().values().stream()
                        .map(PlayerInvestigation::toProto)
                        .toList();

        this.getPlayer().sendPacket(
                new PacketPlayerInvestigationAllInfoNotify(investigationsProto, targetNotify));
        this.getPlayer().sendPacket(new PacketPlayerInvestigationNotify(investigationsProto));
        this.getPlayer().sendPacket(new PacketPlayerInvestigationTargetNotify(targetsProto));

        Grasscutter.getLogger()
                .debug("Loaded {} investigations and {} targets for player {}",
                        investigationsProto.size(),
                        targetsProto.size(),
                        this.getPlayer().getUid());
    }

    private void initInvestigations() {
        var player = this.getPlayer();
        var targets = player.getInvestigationTargets();
        Map<Integer, Integer> totals = new HashMap<>();
        Map<Integer, Integer> completed = new HashMap<>();
        for (var data : GameData.getInvestigationTargetDataMap().values()) {
            if (data.isDisuse()) continue;
            int id = data.getInvestigationId();
            totals.merge(id, 1, Integer::sum);
            var target = targets.computeIfAbsent(data.getId(), ignored -> new PlayerInvestigationTarget());
            target.setTargetId(data.getId());
            target.setInvestigationId(id);
            target.setQuestId(data.getQuestId());
            int total = Math.max(1, data.getProgress());
            target.setTotalProgress(total);
            if (target.getState() != InvestigationTarget.State.State_REWARD_TAKEN_VALUE) {
                int progress = Math.min(total, getProgress(data, total));
                target.setProgress(progress);
                target.setState(progress == total
                        ? InvestigationTarget.State.State_COMPLETE_VALUE
                        : InvestigationTarget.State.State_IN_PROGRESS_VALUE);
            } else {
                target.setProgress(total);
            }
            if (target.getState() != InvestigationTarget.State.State_IN_PROGRESS_VALUE) {
                completed.merge(id, 1, Integer::sum);
            }
        }

        for (var data : GameData.getInvestigationDataMap().values()) {
            int id = data.getId();
            var investigation = player.getInvestigations().computeIfAbsent(id, ignored -> new PlayerInvestigation());
            investigation.setId(id);
            int total = totals.getOrDefault(id, 1);
            investigation.setTotalProgress(total);
            if (investigation.getState() == Investigation.State.State_REWARD_TAKEN_VALUE) {
                investigation.setProgress(total);
                continue;
            }
            int progress = completed.getOrDefault(id, 0);
            investigation.setProgress(progress);
            investigation.setState(progress == total
                    ? Investigation.State.State_COMPLETE_VALUE
                    : Investigation.State.State_IN_PROGRESS_VALUE);
        }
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
            case "TRIGGER_WEAPON_UPGRADE", "TRIGGER_SPECIFIED_WEAPON_UPGRADE", "TRIGGER_WEAPON_PROMOTE",
                    "TRIGGER_WEAR_RELIQUARY", "TRIGGER_RELIQUARY_UPGRADE",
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
            case "TRIGGER_WEAR_RELIQUARY" -> item.isEquipped() && rank >= trigger.intParam(0);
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
        this.getPlayer().sendPacket(new PacketPlayerInvestigationNotify(List.of(investigation.toProto())));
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
        this.getPlayer().sendPacket(new PacketPlayerInvestigationTargetNotify(List.of(target.toProto())));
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
