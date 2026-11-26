package emu.grasscutter.game.hunting;

import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.hunting.ReputationLevelData;
import emu.grasscutter.game.player.Player;
import java.util.Comparator;
import java.util.List;

public record CityReputation(int level, int exp, List<ReputationLevelData> levels) {
    public static CityReputation forPlayer(Player player, int cityId) {
        var levels = GameData.getReputationLevelDataMap().values().stream()
                .filter(row -> row.getCityId() == cityId)
                .sorted(Comparator.comparingInt(ReputationLevelData::getLevel))
                .toList();
        int exp = Math.max(0, player.getCityReputationExp(cityId));
        for (var row : levels) {
            int cost = row.getNextLevelExp();
            if (cost <= 0 || exp < cost) {
                return new CityReputation(row.getLevel(), cost <= 0 ? 0 : exp, levels);
            }
            exp -= cost;
        }
        return new CityReputation(levels.isEmpty() ? 1 : levels.getLast().getLevel(), 0, levels);
    }
}
