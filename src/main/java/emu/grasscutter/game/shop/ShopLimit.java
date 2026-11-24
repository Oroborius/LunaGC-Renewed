package emu.grasscutter.game.shop;

import dev.morphia.annotations.Entity;

@Entity
public class ShopLimit {
    private int shopGoodId;
    private int hasBought;
    private int hasBoughtInPeriod = 0;
    private int nextRefreshTime = 0;

    public int getShopGoodId() {
        return shopGoodId;
    }

    public void setShopGoodId(int shopGoodId) {
        this.shopGoodId = shopGoodId;
    }

    public int getHasBought() {
        return hasBought;
    }

    public void setHasBought(int hasBought) {
        this.hasBought = hasBought;
    }

    public int getNextRefreshTime() {
        return nextRefreshTime;
    }

    public void setNextRefreshTime(int nextRefreshTime) {
        this.nextRefreshTime = nextRefreshTime;
    }

    public boolean isPeriodExpired(int now) {
        return this.nextRefreshTime > 0 && this.nextRefreshTime <= now;
    }

    public int getBoughtInCurrentPeriod(int now) {
        if (this.nextRefreshTime == 0) {
            return this.hasBought;
        }
        return this.isPeriodExpired(now) ? 0 : this.hasBoughtInPeriod;
    }

    public int getHasBoughtInPeriod() {
        return hasBoughtInPeriod;
    }

    public void setHasBoughtInPeriod(int hasBoughtInPeriod) {
        this.hasBoughtInPeriod = hasBoughtInPeriod;
    }
}
