package emu.grasscutter.data.excels.weapon;

import emu.grasscutter.data.*;
import emu.grasscutter.data.common.*;
import java.util.ArrayList;

@ResourceType(name = "WeaponPromoteExcelConfigData.json")
public class WeaponPromoteData extends GameResource {

    private int weaponPromoteId;
    private int promoteLevel;
    private ItemParamData[] costItems;
    private int coinCost;
    private FightPropData[] addProps;
    private int unlockMaxLevel;
    private int requiredPlayerLevel;

    @Override
    public int getId() {
        return (weaponPromoteId << 8) + promoteLevel;
    }

    public int getWeaponPromoteId() {
        return weaponPromoteId;
    }

    public int getPromoteLevel() {
        return promoteLevel;
    }

    public ItemParamData[] getCostItems() {
        return costItems;
    }

    public int getCoinCost() {
        return coinCost;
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
        this.costItems = trim.toArray(new ItemParamData[trim.size()]);
        // Some resource packs ship placeholder ascension materials for newer weapons; use the real ones.
        var fixed = costFixes().get(weaponPromoteId + ":" + promoteLevel);
        if (fixed != null) {
            this.costItems =
                    fixed.stream().map(c -> new ItemParamData(c.get(0), c.get(1))).toArray(ItemParamData[]::new);
        }
        // Trim fight prop data
        ArrayList<FightPropData> parsed = new ArrayList<>(getAddProps().length);
        for (FightPropData prop : getAddProps()) {
            if (prop.getPropType() != null && prop.getValue() != 0f) {
                prop.onLoad();
                parsed.add(prop);
            }
        }
        this.addProps = parsed.toArray(new FightPropData[parsed.size()]);
    }

    private static java.util.Map<String, java.util.List<java.util.List<Integer>>> costFixes;

    private static synchronized java.util.Map<String, java.util.List<java.util.List<Integer>>> costFixes() {
        if (costFixes == null) {
            costFixes = java.util.Map.of();
            try (var in = WeaponPromoteData.class.getResourceAsStream("/weapon-promote-costs.json")) {
                if (in != null) {
                    costFixes =
                            new com.google.gson.Gson()
                                    .fromJson(
                                            new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8),
                                            new com.google.gson.reflect.TypeToken<
                                                    java.util.Map<String, java.util.List<java.util.List<Integer>>>>() {}.getType());
                }
            } catch (Exception ignored) {
                // Without the table the pack's own costs are used.
            }
        }
        return costFixes;
    }
}
