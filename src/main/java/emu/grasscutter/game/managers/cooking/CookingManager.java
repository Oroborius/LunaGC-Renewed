package emu.grasscutter.game.managers.cooking;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.ItemData;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.player.*;
import emu.grasscutter.game.props.ActionReason;
import emu.grasscutter.game.props.WatcherTriggerType;
import emu.grasscutter.game.quest.enums.QuestState;
import emu.grasscutter.net.proto.CookRecipeDataOuterClass;
import emu.grasscutter.net.proto.PlayerCookArgsReqOuterClass.PlayerCookArgsReq;
import emu.grasscutter.net.proto.PlayerCookReqOuterClass.PlayerCookReq;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.packet.send.*;
import io.netty.util.internal.ThreadLocalRandom;
import java.util.*;

public class CookingManager extends BasePlayerManager {
    private static final int MANUAL_SUSPICIOUS_COOK_QUALITY = 1;
    private static final int MANUAL_PERFECT_COOK_QUALITY = 3;
    private static Set<Integer> defaultUnlockedRecipies;

    public CookingManager(Player player) {
        super(player);
    }

    public static void initialize() {
        // Initialize the set of recipies that are unlocked by default.
        defaultUnlockedRecipies = new HashSet<>();

        for (var recipe : GameData.getCookRecipeDataMap().values()) {
            if (recipe.isDefaultUnlocked()) {
                defaultUnlockedRecipies.add(recipe.getId());
            }
        }
    }

    public void grantJadeParcelsQuestRecipe() {
        var quest = this.player.getQuestManager().getQuestById(1100516);
        var inventory = this.player.getInventory();
        if (quest != null && quest.getState() == QuestState.QUEST_STATE_UNFINISHED
                && !this.player.getUnlockedRecipies().containsKey(4101)
                && inventory.getItemById(109404) == null) {
            inventory.addItem(109404, 1, ActionReason.QuestItem);
        }
    }

    /********************
     * Unlocking for recipies.
     ********************/
    public boolean unlockRecipe(int id) {
        if (this.player.getUnlockedRecipies().containsKey(id)) {
            return false; // Recipe already unlocked
        }
        // Tell the client that this blueprint is now unlocked and add the unlocked item to the player.
        this.player.getUnlockedRecipies().put(id, 0);
        this.player.sendPacket(new PacketCookRecipeDataNotify(id));

        return true;
    }

    /********************
     * Perform cooking.
     ********************/
    /**
     * qualityOutputVec is a fixed-size 5-slot array, but recipes don't all have 5 real quality
     * tiers - lower-rank recipes only fill the first 2-4 slots and pad the rest with {count: 0,
     * id: 0} placeholders. A fixed index (e.g. always assuming index 2 is "perfect") reads into
     * that padding for recipes with fewer tiers. When quality is 0 (auto-cook, no QTE result),
     * resolve to whichever tier is actually the highest one this recipe supports - i.e. the last
     * non-padding entry - rather than a hardcoded slot.
     */
    private static int resolveQualityIndex(List<ItemParamData> qualityOutputVec, int quality) {
        if (quality != 0) {
            return quality - 1;
        }
        for (int i = qualityOutputVec.size() - 1; i >= 0; i--) {
            if (qualityOutputVec.get(i).getItemId() != 0) {
                return i;
            }
        }
        return 0;
    }

    public void handlePlayerCookReq(PlayerCookReq req) {
        // Get info from the request.
        int recipeId = req.getRecipeId();
        // quality: 0 = auto-cook (no QTE), 1-3 = manual QTE cook result tier (Strange/Ordinary/
        // Delicious). count: number of dishes cooked in this request.
        int quality = req.getQteQuality();
        int count = Math.max(1, req.getCookCount());
        int avatar = req.getAssistAvatar();

        // Get recipe data.
        var recipeData = GameData.getCookRecipeDataMap().get(recipeId);
        if (recipeData == null) {
            this.player.sendPacket(new PacketPlayerCookRsp(Retcode.RET_FAIL));
            return;
        }

        var recipes = this.player.getUnlockedRecipies();
        if (!recipeData.isDefaultUnlocked() && !recipes.containsKey(recipeId)) {
            this.player.sendPacket(new PacketPlayerCookRsp(Retcode.RET_FAIL));
            return;
        }

        int proficiency = recipes.getOrDefault(recipeId, 0);
        if (quality == 0 && proficiency < recipeData.getMaxProficiency()) {
            this.player.sendPacket(new PacketPlayerCookRsp(Retcode.RET_FAIL));
            return;
        }

        var qualityOutputVec = recipeData.getQualityOutputVec();
        int qualityIndex = resolveQualityIndex(qualityOutputVec, quality);
        if (qualityIndex < 0 || qualityIndex >= qualityOutputVec.size()) {
            this.player.sendPacket(new PacketPlayerCookRsp(Retcode.RET_FAIL));
            return;
        }

        ItemParamData resultParam = qualityOutputVec.get(qualityIndex);
        ItemData resultItemData = GameData.getItemDataMap().get(resultParam.getItemId());
        if (resultItemData == null || resultParam.getCount() <= 0) {
            this.player.sendPacket(new PacketPlayerCookRsp(Retcode.RET_FAIL));
            return;
        }

        if (!player.getInventory().payItems(recipeData.getInputVec(), count, ActionReason.Cook)) {
            this.player.sendPacket(new PacketPlayerCookRsp(Retcode.RET_FAIL));
            return;
        }

        var bonus = GameData.getCookBonusDataMap().get(avatar);
        ItemData specialty = null;
        int specialtyCount = 0;
        if (bonus != null && bonus.getRecipeId() == recipeId
                && this.player.getAvatars().getAvatarById(avatar) != null) {
            specialty = GameData.getItemDataMap().get(bonus.getReplacementItemId());
            int[] odds = bonus.getComplexParamVec();
            if (specialty != null && odds != null && odds.length > 0) {
                int chance = odds[Math.min(qualityIndex, odds.length - 1)];
                for (int i = 0; i < count; i++) {
                    if (ThreadLocalRandom.current().nextInt(100) < chance) {
                        specialtyCount++;
                    }
                }
            }
        }

        List<GameItem> cookResults = new ArrayList<>(2);
        int normalCount = count - specialtyCount;
        if (normalCount > 0) {
            GameItem dish = new GameItem(resultItemData, resultParam.getCount() * normalCount);
            if (this.player.getInventory().addItem(dish)) {
                cookResults.add(dish);
                if (quality == MANUAL_SUSPICIOUS_COOK_QUALITY) {
                    this.player.getAchievements().onSuspiciousDishCooked(normalCount);
                }
            }
        }
        if (specialtyCount > 0) {
            GameItem dish = new GameItem(specialty, specialtyCount);
            if (this.player.getInventory().addItem(dish)) {
                cookResults.add(dish);
            }
        }

        // Advance Battle Pass "Cook 20 Dishes" (ID: 73010)
        this.player.getBattlePassManager().triggerMission(WatcherTriggerType.TRIGGER_DO_COOK, 0, count);

        // Increase player proficiency, if this was a manual perfect cook.
        if (quality == MANUAL_PERFECT_COOK_QUALITY) {
            proficiency = Math.min(proficiency + 1, recipeData.getMaxProficiency());
            this.player.getUnlockedRecipies().put(recipeId, proficiency);
        }

        // Send response.
        this.player.sendPacket(
                new PacketPlayerCookRsp(cookResults, quality, count, recipeId, proficiency));
    }

    /********************
     * Cooking arguments.
     ********************/
    public void handleCookArgsReq(PlayerCookArgsReq req) {
        this.player.sendPacket(new PacketPlayerCookArgsRsp());
    }

    /********************
     * Notify unlocked recipies.
     ********************/
    private void addDefaultUnlocked() {
        // Get recipies that are already unlocked.
        var unlockedRecipies = this.player.getUnlockedRecipies();

        // Get recipies that should be unlocked by default but aren't.
        var additionalRecipies = new HashSet<>(defaultUnlockedRecipies);
        additionalRecipies.removeAll(unlockedRecipies.keySet());

        // Add them to the player.
        for (int id : additionalRecipies) {
            unlockedRecipies.put(id, 0);
        }
    }

    public void sendCookDataNotify() {
        // Default unlocked recipes to player if they don't have them yet.
        this.addDefaultUnlocked();

        // Get unlocked recipes.
        var unlockedRecipes = this.player.getUnlockedRecipies();

        // Construct CookRecipeData protos.
        List<CookRecipeDataOuterClass.CookRecipeData> data = new ArrayList<>();
        unlockedRecipes.forEach(
                (recipeId, proficiency) ->
                        data.add(
                                CookRecipeDataOuterClass.CookRecipeData.newBuilder()
                                        .setRecipeId(recipeId)
                                        .setProficiency(proficiency)
                                        .build()));

        // Send packet.
        this.player.sendPacket(new PacketCookDataNotify(data));
    }
}