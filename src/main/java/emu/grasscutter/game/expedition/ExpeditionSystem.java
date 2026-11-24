package emu.grasscutter.game.expedition;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.DataLoader;
import emu.grasscutter.data.GameData;
import emu.grasscutter.game.avatar.Avatar;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.server.game.*;
import it.unimi.dsi.fastutil.ints.*;
import java.util.List;

public class ExpeditionSystem extends BaseGameSystem {
    private final Int2ObjectMap<List<ExpeditionRewardDataList>> expeditionRewardData;

    public ExpeditionSystem(GameServer server) {
        super(server);
        this.expeditionRewardData = new Int2ObjectOpenHashMap<>();
        this.load();
    }

    public Int2ObjectMap<List<ExpeditionRewardDataList>> getExpeditionRewardDataList() {
        return expeditionRewardData;
    }

    public synchronized List<Integer> getUnlockedRoutes(Player player) {
        return expeditionRewardData.keySet().intStream()
                .filter(routeId -> {
                    var route = GameData.getExpeditionDataMap().get(routeId);
                    return route != null && route.isUnlocked(player);
                })
                .sorted()
                .boxed()
                .toList();
    }

    public void applyPassives(Avatar avatar, ExpeditionInfo assignment) {
        var route = GameData.getExpeditionDataMap().get(assignment.getExpId());
        if (avatar == null || route == null) return;

        String city = Integer.toString(route.getCityId());
        String hours = Integer.toString(assignment.getHourTime());
        for (int skillId : avatar.getProudSkillList()) {
            var skill = GameData.getProudSkillDataMap().get(skillId);
            if (skill == null || skill.getLifeEffectType() == null) continue;
            var parameters = skill.getLifeEffectParams();
            if (parameters == null || parameters.isEmpty() || !city.equals(parameters.getFirst())) continue;
            try {
                switch (skill.getLifeEffectType()) {
                    case "PROUD_EFFECT_EXPEDITION_SHORTEN_TIME" -> {
                        if (parameters.size() < 2) continue;
                        float ratio = Float.parseFloat(parameters.get(1));
                        if (ratio > assignment.getShortenRatio() && ratio < 1) {
                            assignment.setShortenRatio(ratio);
                        }
                    }
                    case "PROUD_EFFECT_EXPEDITION_EXTRA_OUTPUT" -> {
                        if (parameters.size() < 4 || !hours.equals(parameters.get(1))) continue;
                        double bonus = Double.parseDouble(parameters.get(3));
                        if (bonus > assignment.getRewardBonus() && bonus <= 1) {
                            assignment.setRewardBonus(bonus);
                        }
                    }
                }
            } catch (NumberFormatException error) {
                Grasscutter.getLogger().warn("Invalid expedition passive parameters for skill {}", skillId);
            }
        }
    }

    public synchronized void load() {
        getExpeditionRewardDataList().clear();
        try {
            List<ExpeditionRewardInfo> banners =
                    DataLoader.loadList("ExpeditionReward.json", ExpeditionRewardInfo.class);
            if (banners.size() > 0) {
                for (ExpeditionRewardInfo di : banners) {
                    getExpeditionRewardDataList().put(di.getExpId(), di.getExpeditionRewardDataList());
                }
                Grasscutter.getLogger().debug("Expedition reward successfully loaded.");
            } else {
                Grasscutter.getLogger()
                        .error("Unable to load expedition reward. Expedition reward size is 0.");
            }
        } catch (Exception e) {
            Grasscutter.getLogger().error("Unable to load expedition reward.", e);
        }
    }
}
