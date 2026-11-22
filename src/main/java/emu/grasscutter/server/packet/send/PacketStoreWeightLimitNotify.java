package emu.grasscutter.server.packet.send;

import static emu.grasscutter.config.Configuration.INVENTORY_LIMITS;

import emu.grasscutter.net.packet.*;
import emu.grasscutter.net.proto.StoreTypeOuterClass.StoreType;
import emu.grasscutter.net.proto.StoreWeightLimitNotifyOuterClass.StoreWeightLimitNotify;

public class PacketStoreWeightLimitNotify extends BasePacket {

    public PacketStoreWeightLimitNotify() {
        super(PacketOpcodes.StoreWeightLimitNotify);

        StoreWeightLimitNotify p =
                StoreWeightLimitNotify.newBuilder()
                        .setStoreType(StoreType.StoreType_STORE_PACK)
                        .setWeightLimit(INVENTORY_LIMITS.all)
                        .setReliquaryCountLimit(INVENTORY_LIMITS.relics)
                        .setFurnitureCountLimit(INVENTORY_LIMITS.furniture)
                        // SB-41: the bag shows "Inventory capacity 81/0" because the per-store count
                        // limits were never sent. Fields 2, 3 and 6 are unnamed in the 7.0 proto; in
                        // older protos the unnamed ones are the material and weapon count limits.
                        // Each gets its configured limit so the bag can show a capacity (checked in
                        // the UI: the tabs must show /2000).
                        .setDKIEKFJMMIH(INVENTORY_LIMITS.materials)
                        .setKADABCKKMGA(INVENTORY_LIMITS.weapons)
                        .setOAJHCKBKFPP(INVENTORY_LIMITS.materials)
                        .build();

        this.setData(p);
    }
}
