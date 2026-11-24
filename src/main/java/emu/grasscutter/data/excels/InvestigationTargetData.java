package emu.grasscutter.data.excels;

import emu.grasscutter.data.*;
import java.util.List;
import lombok.*;
import lombok.experimental.FieldDefaults;

@ResourceType(
        name = "InvestigationTargetConfigData.json",
        loadPriority = ResourceType.LoadPriority.LOW)
@Getter
@FieldDefaults(level = AccessLevel.PRIVATE)
public class InvestigationTargetData extends GameResource {
    @Getter(onMethod_ = @Override)
    int id;

    int investigationId;
    int questId;
    int progress;
    int rewardId;
    String icon;
    String image;
    long infoDesTextMapHash;
    int sortOrder;
    boolean isDisuse;
    TriggerConfig triggerConfig;

    @Getter
    public static class TriggerConfig {
        private String triggerType;
        private List<String> paramList;

        public int intParam(int index) {
            var value = param(index);
            return value.isEmpty() ? 0 : Integer.parseInt(value);
        }

        public String param(int index) {
            return paramList == null || index >= paramList.size() ? "" : paramList.get(index);
        }
    }
}
