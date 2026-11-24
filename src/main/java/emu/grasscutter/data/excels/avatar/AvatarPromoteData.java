package emu.grasscutter.data.excels.avatar;

import emu.grasscutter.data.*;
import emu.grasscutter.data.common.*;
import java.util.ArrayList;
import java.util.Map;

@ResourceType(name = "AvatarPromoteExcelConfigData.json")
public class AvatarPromoteData extends GameResource {
    private static final int PLACEHOLDER_SPECIALTY = 100057;
    private static final int PLACEHOLDER_COMMON_DROP = 112005;
    private static final int PLACEHOLDER_GEM = 104151;
    private static final int PLACEHOLDER_BOSS_DROP = 113001;

    private record AscensionMaterials(int gem, int specialty, int commonDrop, int bossDrop) {}

    private static final Map<Integer, AscensionMaterials> ASCENSION_MATERIALS = Map.of(
            116, new AscensionMaterials(104141, 101252, 112104, 113076), // Ineffa
            120, new AscensionMaterials(104141, 101261, 112122, 113077), // Flins
            125, new AscensionMaterials(104121, 101268, 112002, 113079)); // Columbina


    private int avatarPromoteId;
    private int promoteLevel;
    private int scoinCost;
    private ItemParamData[] costItems;
    private int unlockMaxLevel;
    private FightPropData[] addProps;
    private int requiredPlayerLevel;

    @Override
    public int getId() {
        return (avatarPromoteId << 8) + promoteLevel;
    }

    public int getAvatarPromoteId() {
        return avatarPromoteId;
    }

    public int getPromoteLevel() {
        return promoteLevel;
    }

    public ItemParamData[] getCostItems() {
        return costItems;
    }

    public int getCoinCost() {
        return scoinCost;
    }

    public FightPropData[] getAddProps() {
        return addProps;
    }

    public int getUnlockMaxLevel() {
        return unlockMaxLevel;
    }

    public int getRequiredPlayerLevel() {
        return requiredPlayerLevel;
    }

    @Override
    public void onLoad() {
        // Trim item params
        ArrayList<ItemParamData> trim = new ArrayList<>(getAddProps().length);
        for (ItemParamData itemParam : getCostItems()) {
            if (itemParam.getId() == 0) {
                continue;
            }
            trim.add(itemParam);
        }
        var materials = ASCENSION_MATERIALS.get(avatarPromoteId);
        if (materials != null
                && trim.stream().anyMatch(item -> item.getId() == PLACEHOLDER_SPECIALTY)
                && trim.stream().anyMatch(item -> item.getId() >= PLACEHOLDER_COMMON_DROP
                        && item.getId() <= PLACEHOLDER_COMMON_DROP + 2)) {
            trim.replaceAll(item -> {
                int id = item.getId();
                int materialId = switch (id) {
                    case PLACEHOLDER_SPECIALTY -> materials.specialty();
                    case PLACEHOLDER_COMMON_DROP, 112006, 112007 ->
                        materials.commonDrop() + (id - PLACEHOLDER_COMMON_DROP);
                    case PLACEHOLDER_GEM, 104152, 104153, 104154 ->
                        materials.gem() + (id - PLACEHOLDER_GEM);
                    case PLACEHOLDER_BOSS_DROP -> materials.bossDrop();
                    default -> id;
                };
                return new ItemParamData(materialId, item.getCount());
            });
        }
        this.costItems = trim.toArray(ItemParamData[]::new);
        // Trim fight prop data (just in case)
        ArrayList<FightPropData> parsed = new ArrayList<>(getAddProps().length);
        for (FightPropData prop : getAddProps()) {
            if (prop.getPropType() != null && prop.getValue() != 0f) {
                prop.onLoad();
                parsed.add(prop);
            }
        }
        this.addProps = parsed.toArray(new FightPropData[parsed.size()]);
    }
}
