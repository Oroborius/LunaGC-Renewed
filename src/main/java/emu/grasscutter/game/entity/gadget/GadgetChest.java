package emu.grasscutter.game.entity.gadget;

import emu.grasscutter.game.player.ProgressTriggers;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.drop.DropSystem;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.gadget.chest.BossChestInteractHandler;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.WatcherTriggerType;
import emu.grasscutter.net.proto.*;
import emu.grasscutter.net.proto.BossChestInfoOuterClass.BossChestInfo;
import emu.grasscutter.net.proto.GadgetInteractReqOuterClass.GadgetInteractReq;
import emu.grasscutter.net.proto.InterOpTypeOuterClass.InterOpType;
import emu.grasscutter.net.proto.InteractTypeOuterClass.InteractType;
import emu.grasscutter.net.proto.SceneGadgetInfoOuterClass.SceneGadgetInfo;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.scripts.constants.ScriptGadgetState;
import emu.grasscutter.scripts.data.SceneGadget;
import emu.grasscutter.server.packet.send.*;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class GadgetChest extends GadgetContent {
    private final Set<Integer> claimedBossRewards = ConcurrentHashMap.newKeySet();
    private volatile List<Integer> qualifiedBossPlayers;

    public GadgetChest(EntityGadget gadget) {
        super(gadget);
    }

    /**
     * @return Whether we should remove the gadget.
     */
    public boolean onInteract(Player player, GadgetInteractReq req) {
        // If bigWorldScript enabled, use new drop system.
        if (Grasscutter.getConfig().server.game.enableScriptInBigWorld) {
            SceneGadget chest = getGadget().getMetaGadget();
            // Fix: Check if metaGadget is null before accessing properties
            if (chest != null) {
                DropSystem dropSystem = player.getServer().getDropSystem();
                if (chest.boss_chest != null && chest.drop_tag != null) {
                    return claimScriptedBossReward(player, req, chest, dropSystem);
                } else if (chest.drop_tag != null || chest.chest_drop_id != 0) {
                    // Normal chest drop
                    // only the owner of the world can open chests.
                    if (player != player.getWorld().getHost()) return false;
                    boolean status = false;
                    if (chest.drop_tag != null) {
                        status = dropSystem.handleChestDrop(chest.drop_tag, chest.level, getGadget());
                    } else if (chest.chest_drop_id != 0) {
                        status = dropSystem.handleChestDrop(chest.chest_drop_id, chest.drop_count, getGadget());
                    }

                    if (status) {
                        getGadget().updateState(ScriptGadgetState.ChestOpened);
                        player.sendPacket(
                                new PacketGadgetInteractRsp(
                                        getGadget(),
                                        InteractType.InteractType_INTERACT_OPEN_CHEST,
                                        InterOpType.InterOpType_INTER_OP_FINISH));
                        player.sendPacket(
                                new PacketWorldChestOpenNotify(
                                        getGadget().getGroupId(), player.getSceneId(), chest.config_id));
                        ProgressTriggers.onChestOpened(
                                player, getGadget().getGadgetId(), player.getSceneId(), getGadget().getPosition());
                        return true;
                    }
                    // if failed, fallback to legacy drop system.
                    Grasscutter.getLogger()
                            .warn(
                                    "Can not solve chest drop: chest_drop_id = {} , drop_tag = {}. Fallback to legacy drop system.",
                                    chest.chest_drop_id,
                                    chest.drop_tag);
                } else {
                    // Chests spawned by the server (like the blossom reward chest created by
                    // BlossomActivity) carry boss chest info but have no drop data in the scene script.
                    // Their resin cost, reward and two step interaction are handled by the legacy chest
                    // interact handler below, so this is not an error.
                    Grasscutter.getLogger()
                            .debug(
                                    "Chest {} has no script drop data: chest_drop_id = {} , drop_tag = {}. Using the legacy drop system.",
                                    getGadget().getId(),
                                    chest.chest_drop_id,
                                    chest.drop_tag);
                }
            }
        }

        // Legacy chest drop system
        var chestInteractHandlerMap =
                getGadget()
                        .getScene()
                        .getWorld()
                        .getServer()
                        .getWorldDataSystem()
                        .getChestInteractHandlerMap();
        var handler = chestInteractHandlerMap.get(getGadget().getGadgetData().getJsonName());
        if (handler == null) {
            Grasscutter.getLogger()
                    .warn(
                            "Could not found the handler of this type of Chests {}",
                            getGadget().getGadgetData().getJsonName());
            return false;
        }

        if (req.getOpType() == InterOpType.InterOpType_INTER_OP_START && handler.isTwoStep()) {
            player.sendPacket(
                    new PacketGadgetInteractRsp(
                            getGadget(), InteractType.InteractType_INTERACT_OPEN_CHEST, InterOpType.InterOpType_INTER_OP_START));
            return false;
        } else {
            boolean success;
            if (handler instanceof BossChestInteractHandler bossChestInteractHandler) {
                success =
                        bossChestInteractHandler.onInteract(
                                this,
                                player,
                                req.getResinCostType()
                                        == ResinCostTypeOuterClass.ResinCostType.ResinCostType_CONDENSE);
            } else {
                success = handler.onInteract(this, player);
            }
            if (!success) {
                return false;
            }

            getGadget().updateState(ScriptGadgetState.ChestOpened);
            player.sendPacket(
                    new PacketGadgetInteractRsp(
                            this.getGadget(),
                            InteractTypeOuterClass.InteractType.InteractType_INTERACT_OPEN_CHEST,
                            InterOpType.InterOpType_INTER_OP_FINISH));
            if (!(handler instanceof BossChestInteractHandler)) {
                ProgressTriggers.onChestOpened(
                        player, getGadget().getGadgetId(), player.getSceneId(), getGadget().getPosition());
            }

            return true;
        }
    }

    private List<Integer> bossRewardPlayers() {
        var qualified = qualifiedBossPlayers;
        return qualified == null
                ? getGadget().getScene().getPlayers().stream().map(Player::getUid).distinct().toList()
                : qualified;
    }

    private synchronized boolean claimScriptedBossReward(
            Player player, GadgetInteractReq req, SceneGadget chest, DropSystem drops) {
        var gadget = getGadget();
        var interact = InteractType.InteractType_INTERACT_OPEN_CHEST;
        var eligible = bossRewardPlayers();
        if (!eligible.contains(player.getUid()) || claimedBossRewards.contains(player.getUid())) {
            player.sendPacket(new PacketGadgetInteractRsp(gadget.getId(), gadget.getGadgetId(),
                    interact, Retcode.RET_GADGET_NOT_EXIST_VALUE));
            return false;
        }
        if (req.getOpType() == InterOpType.InterOpType_INTER_OP_START) {
            player.sendPacket(new PacketGadgetInteractRsp(gadget, interact, req.getOpType()));
            return false;
        }

        int monsterId = 0;
        if (chest.group != null && chest.group.monsters != null) {
            var monster = chest.group.monsters.get(chest.boss_chest.monster_config_id);
            if (monster != null) monsterId = monster.monster_id;
        }
        var rewards = drops.rollBossChestRewards(chest.drop_tag, monsterId, player.getWorldLevel());
        if (rewards.isEmpty()) {
            player.sendPacket(new PacketGadgetInteractRsp(gadget.getId(), gadget.getGadgetId(),
                    interact, Retcode.RET_SVR_ERROR_VALUE));
            return false;
        }
        if (!player.getResinManager().useResin(chest.boss_chest.resin)) {
            player.sendPacket(new PacketGadgetInteractRsp(gadget.getId(), gadget.getGadgetId(),
                    interact, Retcode.RET_RESIN_NOT_ENOUGH_VALUE));
            return false;
        }

        qualifiedBossPlayers = eligible;
        claimedBossRewards.add(player.getUid());
        drops.grantBossChestRewards(player, rewards);
        player.getBattlePassManager().triggerMission(WatcherTriggerType.TRIGGER_WORLD_BOSS_REWARD,
                chest.boss_chest.monster_config_id, 1);
        player.sendPacket(new PacketGadgetInteractRsp(gadget, interact, InterOpType.InterOpType_INTER_OP_FINISH));

        if (claimedBossRewards.containsAll(eligible)) {
            gadget.updateState(ScriptGadgetState.ChestOpened);
            return true;
        }
        gadget.getScene().updateEntity(gadget);
        return false;
    }

    public void onBuildProto(SceneGadgetInfo.Builder gadgetInfo) {
        if (getGadget().getMetaGadget() == null) {
            return;
        }

        var bossChest = getGadget().getMetaGadget().boss_chest;
        if (bossChest != null) {
            var players = bossRewardPlayers();

            gadgetInfo.setBossChest(
                    BossChestInfo.newBuilder()
                            .setMonsterConfigId(bossChest.monster_config_id)
                            .setResin(bossChest.resin)
                            .addAllQualifyUidList(players)
                            .addAllRemainUidList(players.stream().filter(uid -> !claimedBossRewards.contains(uid)).toList())
                            .build());
        }
    }
}
