package emu.grasscutter.data.excels;

import emu.grasscutter.data.GameResource;
import emu.grasscutter.data.ResourceType;
import java.util.List;
import lombok.Getter;

@Getter
@ResourceType(name = "GCGDeckExcelConfigData.json")
public final class TcgDeckData extends GameResource {
    private int id;
    private List<Integer> characterList = List.of();
    private List<Integer> cardList = List.of();
}
