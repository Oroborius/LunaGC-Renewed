package emu.grasscutter.game.shop;

import static emu.grasscutter.config.Configuration.GAME_OPTIONS;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.*;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.ShopGoodsData;
import emu.grasscutter.server.game.*;
import emu.grasscutter.utils.Utils;
import it.unimi.dsi.fastutil.ints.*;
import java.util.*;

public class ShopSystem extends BaseGameSystem {
    private static final int REFRESH_HOUR = 4; // In GMT+8 server
    private static final String TIME_ZONE = "Asia/Shanghai"; // GMT+8 Timezone
    private final Int2ObjectMap<List<ShopInfo>> shopData;
    private final Int2ObjectMap<List<ItemParamData>> shopChestData;

    public ShopSystem(GameServer server) {
        super(server);
        this.shopData = new Int2ObjectOpenHashMap<>();
        this.shopChestData = new Int2ObjectOpenHashMap<>();
        this.load();
    }

    public static int getShopNextRefreshTime(ShopInfo shopInfo) {
        int refreshInterval = Math.max(1, shopInfo.getShopRefreshParam());
        return switch (shopInfo.getShopRefreshType()) {
            case SHOP_REFRESH_DAILY -> Utils.getNextTimestampOfThisHour(
                    REFRESH_HOUR, TIME_ZONE, refreshInterval);
            case SHOP_REFRESH_WEEKLY -> Utils.getNextTimestampOfThisHourInNextWeek(
                    REFRESH_HOUR, TIME_ZONE, refreshInterval);
            case SHOP_REFRESH_MONTHLY -> Utils.getNextTimestampOfThisHourInNextMonth(
                    REFRESH_HOUR, TIME_ZONE, refreshInterval);
            default -> 0;
        };
    }

    /**
     * The item a rotating shop slot sells this month. Slots advance one entry (by rotateOrder) on
     * the 1st of each month at the shop refresh hour, counted from October 2020.
     */
    public static int getRotatedItemId(int rotateId) {
        var entries =
                GameData.getShopRotateDataMap().values().stream()
                        .filter(r -> r.getRotateId() == rotateId)
                        .sorted(java.util.Comparator.comparingInt(
                                emu.grasscutter.data.excels.ShopRotateData::getRotateOrder))
                        .toList();
        if (entries.isEmpty()) return 0;
        var now =
                java.time.ZonedDateTime.now(java.time.ZoneId.of(TIME_ZONE)).minusHours(REFRESH_HOUR);
        int months = (now.getYear() - 2020) * 12 + (now.getMonthValue() - 10);
        return entries.get(Math.floorMod(months, entries.size())).getItemId();
    }

    public Int2ObjectMap<List<ShopInfo>> getShopData() {
        return shopData;
    }

    public List<ItemParamData> getShopChestData(int chestId) {
        return this.shopChestData.get(chestId);
    }

    private void loadShop() {
        getShopData().clear();
        try {
            List<ShopTable> banners = DataLoader.loadList("Shop.json", ShopTable.class);
            if (banners.size() > 0) {
                for (ShopTable shopTable : banners) {
                    shopTable.getItems().forEach(ShopInfo::removeVirtualCosts);
                    // Rotating slots follow the game data, not a fixed item from Shop.json.
                    shopTable.getItems().forEach(goods -> {
                        var excel = GameData.getShopGoodsDataMap().get(goods.getGoodsId());
                        if (excel != null && excel.getRotateId() > 0) goods.setRotateId(excel.getRotateId());
                    });
                    getShopData().put(shopTable.getShopId(), shopTable.getItems());
                }
                Grasscutter.getLogger().debug("Shop data successfully loaded.");
            } else {
                Grasscutter.getLogger().error("Unable to load shop data. Shop data size is 0.");
            }

            if (GAME_OPTIONS.enableShopItems) {
                GameData.getShopGoodsDataEntries()
                        .forEach(
                                (k, v) -> {
                                    var stock = getShopData().computeIfAbsent(k.intValue(), id -> new ArrayList<>());
                                    var goodsIds = new IntOpenHashSet();
                                    stock.forEach(goods -> goodsIds.add(goods.getGoodsId()));
                                    for (ShopGoodsData goods : v) {
                                        if (goods.getItemId() > 0 && goodsIds.add(goods.getGoodsId())) {
                                            stock.add(new ShopInfo(goods));
                                        }
                                    }
                                });
            }
        } catch (Exception e) {
            Grasscutter.getLogger().error("Unable to load shop data.", e);
        }
    }

    private void loadShopChest() {
        shopChestData.clear();
        try {
            Map<Integer, String> chestMap =
                    DataLoader.loadMap("ShopChest.v2.json", Integer.class, String.class);
            chestMap.forEach(
                    (chestId, itemStr) -> {
                        if (itemStr.isEmpty()) return;
                        var entries = itemStr.split(",");
                        var list = new ArrayList<ItemParamData>(entries.length);
                        for (var entry : entries) {
                            var idAndCount = entry.split(":");
                            int id = Integer.parseInt(idAndCount[0]);
                            int count = Integer.parseInt(idAndCount[1]);
                            list.add(new ItemParamData(id, count));
                        }
                        this.shopChestData.put((int) chestId, list);
                    });
            Grasscutter.getLogger().debug("Loaded " + chestMap.size() + " ShopChest entries.");
        } catch (Exception e) {
            Grasscutter.getLogger().error("Unable to load ShopChest data.", e);
        }
    }

    public synchronized void load() {
        loadShop();
        loadShopChest();
    }

    public GameServer getServer() {
        return server;
    }
}
