package emu.grasscutter.game.theater;

import emu.grasscutter.data.excels.theater.TheaterScheduleData;
import emu.grasscutter.utils.FileUtils;
import emu.grasscutter.utils.JsonUtils;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public record TheaterSeason(TheaterScheduleData schedule, LocalDateTime begin, LocalDateTime end) {
    private static final List<TheaterScheduleData> SCHEDULES = loadSchedules();

    private static final Comparator<TheaterScheduleData> BY_START =
            Comparator.comparing(TheaterScheduleData::getBeginTime)
                    .thenComparingInt(TheaterScheduleData::getScheduleId);

    private static List<TheaterScheduleData> loadSchedules() {
        // Keep the schedule IDs and windows from 7.0 when the server has mixed-version resources.
        var bytes = FileUtils.readResource("/defaults/TheaterSchedule70.json");
        var rows = JsonUtils.decode(
                new String(bytes, StandardCharsets.UTF_8), TheaterScheduleData[].class);
        Arrays.stream(rows).forEach(TheaterScheduleData::parseWindow);
        return List.of(rows);
    }

    public static Optional<TheaterSeason> current() {
        return current(LocalDateTime.now());
    }

    static Optional<TheaterSeason> current(LocalDateTime now) {
        var active = SCHEDULES.stream()
                .filter(row -> !now.isBefore(row.getBeginTime()) && now.isBefore(row.getEndTime()))
                .max(BY_START);
        if (active.isPresent()) {
            var row = active.get();
            return Optional.of(new TheaterSeason(row, row.getBeginTime(), row.getEndTime()));
        }

        // After the published rotation ends, repeat the latest elapsed season's roster.
        // Use monthly windows at the Theater's 04:00 server-time reset.
        var begin = now.toLocalDate().withDayOfMonth(1).atTime(4, 0);
        if (now.isBefore(begin)) {
            begin = begin.minusMonths(1);
        }
        var windowStart = begin;
        return SCHEDULES.stream()
                .filter(row -> !now.isBefore(row.getEndTime()))
                .max(BY_START)
                .map(row -> new TheaterSeason(row, windowStart, windowStart.plusMonths(1)));
    }

    public int beginTimestamp() {
        return (int) begin.atZone(ZoneId.systemDefault()).toEpochSecond();
    }

    public int endTimestamp() {
        return (int) end.atZone(ZoneId.systemDefault()).toEpochSecond();
    }
}
