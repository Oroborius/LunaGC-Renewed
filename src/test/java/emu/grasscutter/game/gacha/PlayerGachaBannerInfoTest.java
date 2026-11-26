package emu.grasscutter.game.gacha;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PlayerGachaBannerInfoTest {
    private static final int[] JADE_WEAPONS = {13505, 11505};
    private static final int[] HOMA_WEAPONS = {13501, 12502};

    @Test
    void courseResetsOnRotationEvenWhenTheTargetIsStillFeatured() {
        var state = new PlayerGachaBannerInfo();
        state.useWishSchedule(1313, JADE_WEAPONS);
        state.setWishItemId(11505);
        state.setFailedChosenItemPulls(1);
        state.setPity5(42);
        state.setFailedFeaturedItemPulls(5, 1);

        assertEquals(11505, state.getWishItemForSchedule(1313, JADE_WEAPONS));
        state.useWishSchedule(1313, JADE_WEAPONS);
        assertEquals(1, state.getFailedChosenItemPulls());

        assertEquals(0, state.getWishItemForSchedule(1323, JADE_WEAPONS));
        state.useWishSchedule(1323, JADE_WEAPONS);
        assertEquals(0, state.getWishItemId());
        assertEquals(0, state.getFailedChosenItemPulls());
        assertEquals(42, state.getPity5());
        assertEquals(1, state.getFailedFeaturedItemPulls(5));
    }

    @Test
    void courseCannotAwardAnItemRemovedFromAReusedSchedule() {
        var state = new PlayerGachaBannerInfo();
        state.useWishSchedule(1313, JADE_WEAPONS);
        state.setWishItemId(11505);
        state.setFailedChosenItemPulls(1);

        assertEquals(0, state.getWishItemForSchedule(1313, HOMA_WEAPONS));
        state.useWishSchedule(1313, HOMA_WEAPONS);
        assertEquals(0, state.getWishItemId());
        assertEquals(0, state.getFailedChosenItemPulls());
    }

    @Test
    void courseDoesNotReturnWhenTheRotationComesBack() {
        var state = new PlayerGachaBannerInfo();
        state.useWishSchedule(6415, JADE_WEAPONS);
        state.setWishItemId(11505);
        state.setFailedChosenItemPulls(1);

        state.useWishSchedule(6425, HOMA_WEAPONS); // another phase is shown
        state.useWishSchedule(6415, JADE_WEAPONS); // the rotation returns
        assertEquals(0, state.getWishItemId());
        assertEquals(0, state.getFailedChosenItemPulls());
    }
}
