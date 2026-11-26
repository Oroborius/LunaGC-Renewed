package emu.grasscutter.game.shop;

import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.ShopGoodsData;
import java.util.*;
import lombok.*;

public class ShopInfo {
    @Getter @Setter private int goodsId = 0;
    @Setter private ItemParamData goodsItem;
    /** Monthly rotating slot (ShopRotateExcelConfigData); 0 for a fixed item. */
    @Getter @Setter private int rotateId = 0;
    @Getter @Setter private int scoin = 0;
    @Getter @Setter private List<ItemParamData> costItemList;
    @Getter @Setter private int boughtNum = 0;
    @Getter @Setter private int buyLimit = 0;
    @Getter @Setter private int beginTime = 0;
    @Getter @Setter private int endTime = 1924992000;
    @Getter @Setter private int minLevel = 0;
    @Getter @Setter private int requiredHomeLevel;
    @Getter @Setter private int maxLevel = 61;
    @Getter @Setter private List<Integer> preGoodsIdList = new ArrayList<>();
    @Getter @Setter private int mcoin = 0;
    @Getter @Setter private int hcoin = 0;
    @Getter @Setter private int disableType = 0;
    @Getter @Setter private int secondarySheetId = 0;

    private String refreshType;
    @Setter private transient ShopRefreshType shopRefreshType;
    @Getter @Setter private int shopRefreshParam;

    public ShopInfo(ShopGoodsData sgd) {
        this.goodsId = sgd.getGoodsId();
        this.goodsItem = new ItemParamData(sgd.getItemId(), sgd.getItemCount());
        this.scoin = sgd.getCostScoin();
        this.mcoin = sgd.getCostMcoin();
        this.hcoin = sgd.getCostHcoin();
        this.buyLimit = sgd.getBuyLimit();

        this.minLevel = sgd.getMinPlayerLevel();
        this.requiredHomeLevel = sgd.getRequiredHomeLevel();
        this.maxLevel = sgd.getMaxPlayerLevel();
        this.costItemList =
                sgd.getCostItems().stream()
                        .filter(x -> x.getId() != 0)
                        .map(x -> new ItemParamData(x.getId(), x.getCount()))
                        .toList();
        this.secondarySheetId = sgd.getSubTabId();
        this.rotateId = sgd.getRotateId();
        this.shopRefreshType = sgd.getRefreshType();
        this.shopRefreshParam = sgd.getRefreshParam();
    }

    /** The item on sale; for a rotating slot, the current month's entry of the rotation. */
    public ItemParamData getGoodsItem() {
        if (this.rotateId > 0) {
            int itemId = ShopSystem.getRotatedItemId(this.rotateId);
            if (itemId > 0) {
                int count = this.goodsItem != null ? Math.max(1, this.goodsItem.getCount()) : 1;
                return new ItemParamData(itemId, count);
            }
        }
        return this.goodsItem;
    }

    public boolean isAvailableAt(int now) {
        return now >= beginTime && (endTime == 0 || now < endTime);
    }

    public ShopRefreshType getShopRefreshType() {
        if (refreshType == null) {
            return shopRefreshType == null ? ShopRefreshType.NONE : shopRefreshType;
        }
        return switch (refreshType) {
            case "SHOP_REFRESH_DAILY" -> ShopInfo.ShopRefreshType.SHOP_REFRESH_DAILY;
            case "SHOP_REFRESH_WEEKLY" -> ShopInfo.ShopRefreshType.SHOP_REFRESH_WEEKLY;
            case "SHOP_REFRESH_MONTHLY" -> ShopInfo.ShopRefreshType.SHOP_REFRESH_MONTHLY;
            default -> ShopInfo.ShopRefreshType.NONE;
        };
    }

    private boolean evaluateVirtualCost(ItemParamData item) {
        return switch (item.getId()) {
            case 201 -> {
                this.hcoin += item.getCount();
                yield true;
            }
            case 203 -> {
                this.mcoin += item.getCount();
                yield true;
            }
            default -> false;
        };
    }

    public void removeVirtualCosts() {
        if (this.costItemList != null) this.costItemList.removeIf(item -> evaluateVirtualCost(item));
    }

    public enum ShopRefreshType {
        NONE(0),
        SHOP_REFRESH_DAILY(1),
        SHOP_REFRESH_WEEKLY(2),
        SHOP_REFRESH_MONTHLY(3);

        private final int value;

        ShopRefreshType(int value) {
            this.value = value;
        }

        public int value() {
            return value;
        }
    }
}
