package emu.grasscutter.game.gacha;

import dev.morphia.annotations.Entity;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.gacha.GachaBanner.BannerType;

@Entity
public class PlayerGachaInfo {
    private PlayerGachaBannerInfo standardBanner;
    private PlayerGachaBannerInfo beginnerBanner;
    private PlayerGachaBannerInfo eventCharacterBanner;
    private PlayerGachaBannerInfo eventWeaponBanner;
    private PlayerGachaBannerInfo chronicleBanner;

    public PlayerGachaInfo() {
        this.standardBanner = new PlayerGachaBannerInfo();
        this.eventCharacterBanner = new PlayerGachaBannerInfo();
        this.eventWeaponBanner = new PlayerGachaBannerInfo();
    }

    public PlayerGachaBannerInfo getStandardBanner() {
        if (this.standardBanner == null) this.standardBanner = new PlayerGachaBannerInfo();
        return this.standardBanner;
    }

    public PlayerGachaBannerInfo getBeginnerBanner() {
        if (this.beginnerBanner == null) this.beginnerBanner = new PlayerGachaBannerInfo();
        return this.beginnerBanner;
    }

    public PlayerGachaBannerInfo getEventCharacterBanner() {
        if (this.eventCharacterBanner == null) this.eventCharacterBanner = new PlayerGachaBannerInfo();
        return this.eventCharacterBanner;
    }

    public PlayerGachaBannerInfo getEventWeaponBanner() {
        if (this.eventWeaponBanner == null) this.eventWeaponBanner = new PlayerGachaBannerInfo();
        return this.eventWeaponBanner;
    }

    public PlayerGachaBannerInfo getChronicleBanner() {
        if (this.chronicleBanner == null) this.chronicleBanner = new PlayerGachaBannerInfo();
        return this.chronicleBanner;
    }

    public PlayerGachaBannerInfo getBannerInfo(GachaBanner banner, int ownerId) {
        if (banner.isBeginnerBanner()) {
            if (this.beginnerBanner == null) {
                // Older Beginner banners used the character event state. Recover their count
                // from the dedicated history so completed banners remain completed.
                int recorded = DatabaseHelper.getGachaRecords(
                        ownerId, 0, BannerType.BEGINNER.gachaType, 20).size();
                this.getBeginnerBanner().setTotalPulls(recorded);
            }
            return this.beginnerBanner;
        }
        return switch (banner.getBannerType()) {
            case STANDARD -> this.getStandardBanner();
            case BEGINNER -> throw new IllegalStateException("Beginner banner must have dedicated state");
            case EVENT, CHARACTER, CHARACTER2 -> this.getEventCharacterBanner();
            case WEAPON -> this.getEventWeaponBanner();
            case CHRONICLE -> this.getChronicleBanner();
        };
    }
}
