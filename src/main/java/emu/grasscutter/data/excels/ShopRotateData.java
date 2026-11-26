package emu.grasscutter.data.excels;

import emu.grasscutter.data.*;
import lombok.Getter;

/** One entry of a monthly rotating shop slot (e.g. the Starglitter Exchange characters and weapons). */
@ResourceType(name = "ShopRotateExcelConfigData.json")
@Getter
public class ShopRotateData extends GameResource {
    private int id;
    private int rotateId;
    private int itemId;
    private int rotateOrder;

    @Override
    public int getId() {
        return this.id;
    }
}
