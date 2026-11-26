package emu.grasscutter.game.theater;

import com.google.gson.annotations.SerializedName;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.GameData;
import emu.grasscutter.data.excels.monster.MonsterData;
import emu.grasscutter.utils.FileUtils;
import emu.grasscutter.utils.JsonUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public record TheaterAct(
        int difficultyId, int coins, int monsterLevel, List<Stage> stages, Cast cast) {
    static final int FIRST_ACT = 1;
    static final int FIRST_ACT_FLOWERS = 90;

    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    public static final class Stage {
        @SerializedName(value = "Id", alternate = "id")
        private int id;
        private int tag;
        private int monsterPreviewId;
    }

    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    public static final class Cast {
        private int avatarConfigId;
        @SerializedName("MFNFDFPOAMC")
        private List<Integer> openingAvatarIds;
        @SerializedName("GCLLBFHCLFK")
        private List<Integer> openingTrialIds;
    }

    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    private static final class Schedule {
        private int scheduleId;
        private int avatarConfigId;
        @SerializedName("LNCBPPGCCOA")
        private List<Integer> difficultyIds;
    }

    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    private static final class Difficulty {
        private int difficultyId;
        private int difficultyLevel;
        @SerializedName("DIKFLAGKNGE")
        private int stagePool;
        @SerializedName("NBCAHEEOOGJ")
        private int initialCoins;
    }

    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    private static final class FightRule {
        private int poolId;
        private int monsterLevel;
        @SerializedName("IGFPJCFIDHE")
        private int act;
        @SerializedName("AEBFNBKHBGI")
        private List<StageChoice> choices;
    }

    @lombok.Getter
    @lombok.experimental.Accessors(fluent = true)
    private static final class StageChoice {
        private int weight;
        private List<Integer> tagList;
    }

    private static final class MonsterPreview {
        private int id;
        private List<MonsterPreviewEntry> monsterPreviewInfo;
    }

    private static final class MonsterPreviewEntry {
        private int monsterPreviewDescribeId;
    }

    private static final class Previews {
        private static final List<MonsterPreview> DATA = loadTable(
                "BinOutput/MonsterPreview/MonsterPreview_RoleCombatLevel.json", MonsterPreview[].class);
    }

    static List<Integer> monsterIds(Stage stage) {
        return Previews.DATA.stream()
                .filter(row -> row.id == stage.monsterPreviewId() && row.monsterPreviewInfo != null)
                .findFirst()
                .stream()
                .flatMap(row -> row.monsterPreviewInfo.stream())
                .map(entry -> GameData.getMonsterDataMap().values().stream()
                        .filter(monster -> monster.getDescribeId() == entry.monsterPreviewDescribeId)
                        .mapToInt(MonsterData::getId)
                        .min().orElse(0))
                .filter(id -> id != 0)
                .distinct()
                .toList();
    }

    private static final class Tables {
        private static final List<Schedule> SCHEDULES = load("Schedule", Schedule[].class);
        private static final List<Difficulty> DIFFICULTIES = load("Difficulty", Difficulty[].class);
        private static final List<FightRule> FIGHT_RULES = load("FightRule", FightRule[].class);
        private static final List<Stage> STAGES = load("Level", Stage[].class);
        private static final List<Cast> CASTS = load("AvatarConfig", Cast[].class);
    }

    public static Optional<TheaterAct> first(TheaterSeason season, int difficultyId) {
        var schedule = Tables.SCHEDULES.stream()
                .filter(row -> row.scheduleId() == season.schedule().getScheduleId())
                .findFirst();
        if (schedule.isEmpty() || schedule.get().difficultyIds() == null) {
            return Optional.empty();
        }

        var difficulty = Tables.DIFFICULTIES.stream()
                .filter(row -> schedule.get().difficultyIds().contains(row.difficultyId()))
                .filter(row -> row.difficultyId() == difficultyId || row.difficultyLevel() == difficultyId)
                .findFirst();
        var cast = Tables.CASTS.stream()
                .filter(row -> row.avatarConfigId() == schedule.get().avatarConfigId())
                .findFirst();
        if (difficulty.isEmpty() || cast.isEmpty()) {
            return Optional.empty();
        }

        var mode = difficulty.get();
        return Tables.FIGHT_RULES.stream()
                .filter(row -> row.poolId() == mode.stagePool() && row.act() == FIRST_ACT)
                .findFirst()
                .flatMap(rule -> rule.choices().stream()
                        .filter(choice -> choice.tagList() != null)
                        .max(Comparator.comparingInt(StageChoice::weight))
                        .map(choice -> new TheaterAct(mode.difficultyId(), mode.initialCoins(),
                                rule.monsterLevel(), Tables.STAGES.stream()
                                        .filter(stage -> choice.tagList().contains(stage.tag()))
                                        .sorted(Comparator.comparingInt(Stage::id))
                                        .toList(), cast.get())))
                .filter(act -> !act.stages().isEmpty());
    }

    private static <T> List<T> load(String table, Class<T[]> type) {
        return loadTable("ExcelBinOutput/RoleCombat" + table + "ExcelConfigData.json", type);
    }

    private static <T> List<T> loadTable(String path, Class<T[]> type) {
        var file = FileUtils.getResourcePath(path);
        try {
            return Arrays.asList(JsonUtils.decode(Files.readString(file), type));
        } catch (IOException | RuntimeException e) {
            Grasscutter.getLogger().warn("Could not load Theater data from {}", file, e);
            return List.of();
        }
    }
}
