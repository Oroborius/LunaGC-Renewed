package emu.grasscutter.data.excels.theater;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import lombok.Getter;

@Getter
public class TheaterScheduleData   {
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");

    private int scheduleId;
    private String beginTimeStr;
    private String endTimeStr;
    private transient LocalDateTime beginTime;
    private transient LocalDateTime endTime;

    public void parseWindow() {
        beginTime = LocalDateTime.parse(beginTimeStr, DATE_FORMAT);
        endTime = LocalDateTime.parse(endTimeStr, DATE_FORMAT).plusSeconds(1);
    }
}
