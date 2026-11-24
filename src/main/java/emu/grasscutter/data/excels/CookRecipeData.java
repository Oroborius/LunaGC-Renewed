package emu.grasscutter.data.excels;

import emu.grasscutter.data.*;
import emu.grasscutter.data.ResourceType.LoadPriority;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.game.inventory.MaterialType;
import java.util.List;
import lombok.Getter;

@ResourceType(
        name = {"CookRecipeExcelConfigData.json"},
        loadPriority = LoadPriority.LOW)
@Getter
public class CookRecipeData extends GameResource {
    @Getter(onMethod_ = @Override)
    private int id;

    private int rankLevel;
    private boolean isDefaultUnlocked;
    private int maxProficiency;

    private List<ItemParamData> inputVec;
    private List<ItemParamData> qualityOutputVec;

    @Override
    public void onLoad() {
        if (containsOnlyDishes(inputVec) && !containsOnlyDishes(qualityOutputVec)) {
            var dishes = inputVec;
            inputVec = qualityOutputVec;
            qualityOutputVec = dishes;
        }
    }

    private static boolean containsOnlyDishes(List<ItemParamData> items) {
        boolean foundDish = false;
        for (var entry : items) {
            if (entry.getItemId() == 0) {
                continue;
            }
            var item = GameData.getItemDataMap().get(entry.getItemId());
            if (item == null || (item.getMaterialType() != MaterialType.MATERIAL_FOOD
                    && item.getMaterialType() != MaterialType.MATERIAL_NOTICE_ADD_HP)) {
                return false;
            }
            foundDish = true;
        }
        return foundDish;
    }
}
