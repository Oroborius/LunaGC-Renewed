package emu.grasscutter.data.excels.avatar;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.*;
import emu.grasscutter.data.common.*;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@ResourceType(name = "AvatarPromoteExcelConfigData.json")
public class AvatarPromoteData extends GameResource {
    private static final Map<String, List<List<Integer>>> COST_FIXES = loadCostFixes();

    private static Map<String, List<List<Integer>>> loadCostFixes() {
        try (var stream = AvatarPromoteData.class.getResourceAsStream("/avatar-promote-costs.json")) {
            if (stream != null) {
                return new Gson().fromJson(
                        new InputStreamReader(stream, StandardCharsets.UTF_8),
                        new TypeToken<Map<String, List<List<Integer>>>>() {}.getType());
            }
        } catch (IOException e) {
            Grasscutter.getLogger().warn("Could not load character ascension costs", e);
        }
        return Map.of();
    }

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
        var fixed = COST_FIXES.get(avatarPromoteId + ":" + promoteLevel);
        if (fixed != null) {
            this.costItems = fixed.stream()
                    .map(cost -> new ItemParamData(cost.get(0), cost.get(1)))
                    .toArray(ItemParamData[]::new);
        } else {
            this.costItems = trim.toArray(ItemParamData[]::new);
        }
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
