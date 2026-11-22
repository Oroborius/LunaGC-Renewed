package emu.grasscutter.game.gacha;

import static org.junit.jupiter.api.Assertions.*;

import emu.grasscutter.game.gacha.BannerFrames.BannerInfo;
import emu.grasscutter.game.gacha.BannerFrames.Frame;
import emu.grasscutter.game.gacha.BannerRotationState.TickResult;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Pure unit tests (no server start) for the banner rotation/pin state machine and frame matching. */
public final class BannerRotationTest {
    private static final long I = 300_000L; // 5 min interval

    @Test
    public void rotatesOnInterval() {
        var s = new BannerRotationState(3, I, 0);
        assertEquals(0, s.getIndex());
        assertEquals(I, s.getCurrentDeadline());
        assertEquals(TickResult.NONE, s.tick(I - 1));
        assertEquals(TickResult.ROTATED, s.tick(I));
        assertEquals(1, s.getIndex());
        assertEquals(2 * I, s.getCurrentDeadline());
        s.tick(2 * I);
        s.tick(3 * I);
        assertEquals(0, s.getIndex()); // wraps
    }

    @Test
    public void timedPinFreezesThenResumes() {
        var s = new BannerRotationState(5, I, 0);
        s.tick(I); // -> 1
        s.pin(3, 60 * 60_000L, I + 10);
        assertTrue(s.isPinned());
        assertEquals(3, s.getIndex());
        assertEquals(1, s.getResumeIndex());
        assertEquals(I + 10 + 3_600_000L, s.getCurrentDeadline());
        // Rotation deadlines pass, nothing moves while pinned.
        for (long t = 2 * I; t < I + 10 + 3_600_000L; t += I) assertEquals(TickResult.NONE, s.tick(t));
        assertEquals(3, s.getIndex());
        long exp = I + 10 + 3_600_000L;
        assertEquals(TickResult.PIN_EXPIRED, s.tick(exp));
        assertFalse(s.isPinned());
        assertEquals(1, s.getIndex()); // back where it was
        assertEquals(exp + I, s.getCurrentDeadline()); // full interval
        assertEquals(TickResult.ROTATED, s.tick(exp + I));
        assertEquals(2, s.getIndex());
    }

    @Test
    public void indefinitePinAndUnpin() {
        var s = new BannerRotationState(4, I, 0);
        s.pin(2, 0, 5);
        assertEquals(-1, s.getCurrentDeadline());
        assertEquals(TickResult.NONE, s.tick(Long.MAX_VALUE / 2));
        assertEquals(2, s.getIndex());
        assertTrue(s.unpin(1000));
        assertEquals(0, s.getIndex());
        assertEquals(1000 + I, s.getCurrentDeadline());
        assertFalse(s.unpin(2000));
    }

    @Test
    public void repinKeepsOriginalResumePoint() {
        var s = new BannerRotationState(6, I, 0);
        s.pin(4, 0, 1);
        s.pin(5, 10, 2);
        assertEquals(5, s.getIndex());
        assertEquals(0, s.getResumeIndex());
        assertEquals(TickResult.PIN_EXPIRED, s.tick(12));
        assertEquals(0, s.getIndex());
    }

    @Test
    public void stepWrapsAndUnpins() {
        var s = new BannerRotationState(3, I, 0);
        s.step(-1, 7);
        assertEquals(2, s.getIndex());
        assertEquals(7 + I, s.getCurrentDeadline());
        s.pin(1, 0, 8);
        s.step(1, 9);
        assertFalse(s.isPinned());
        assertEquals(2, s.getIndex()); // relative to the pinned frame
        assertEquals(-1, s.getResumeIndex());
    }

    @Test
    public void singleFrameNeverRotates() {
        var s = new BannerRotationState(1, I, 0);
        assertEquals(-1, s.getCurrentDeadline());
        assertEquals(TickResult.NONE, s.tick(10 * I));
        assertThrows(IndexOutOfBoundsException.class, () -> s.pin(1, 0, 0));
    }

    private static List<Frame> frames() {
        return List.of(
                new Frame(
                        0,
                        "Banners1.1.1.json",
                        List.of(
                                new BannerInfo(301, "1.1 Venti", new int[] {1022}, new int[] {1025}),
                                new BannerInfo(200, "Standard", new int[0], new int[0])),
                        null),
                new Frame(
                        1,
                        "Banners1.2.1.json",
                        List.of(new BannerInfo(301, "1.2 Ganyu", new int[] {1037}, new int[] {1023})),
                        null),
                new Frame(
                        2,
                        "5.6 Banners/Banners-2.json",
                        List.of(new BannerInfo(400, "5.6 Ganyu rerun", new int[] {1037}, new int[0])),
                        null),
                new Frame(3, "Broken.json", List.of(), "JsonSyntaxException"));
    }

    @Test
    public void findByTextAndIds() {
        var f = frames();
        assertEquals(List.of(1, 2), BannerFrames.find(f, "GANYU").stream().map(Frame::index).toList());
        assertEquals(List.of(1, 2), BannerFrames.find(f, "1037").stream().map(Frame::index).toList());
        assertEquals(List.of(1, 2), BannerFrames.find(f, "10000037").stream().map(Frame::index).toList());
        assertEquals(List.of(0), BannerFrames.find(f, "1025").stream().map(Frame::index).toList());
        assertTrue(BannerFrames.find(f, "nobody").isEmpty());
        assertEquals(1037, BannerFrames.normalizeItemId(10000037));
        assertEquals(1102, BannerFrames.normalizeItemId(10000102));
        assertEquals(11501, BannerFrames.normalizeItemId(11501));
    }

    @Test
    public void resolvePinTargets() {
        var f = frames();
        assertEquals(1, BannerFrames.resolve(f, "2", false).index()); // 1-based index
        assertEquals(2, BannerFrames.resolve(f, "5.6 banners\\Banners-2.json", false).index());
        assertEquals(2, BannerFrames.resolve(f, "Banners-2.json", false).index()); // unique file name
        assertEquals(0, BannerFrames.resolve(f, "venti", false).index());
        var amb = BannerFrames.resolve(f, "ganyu", false);
        assertFalse(amb.isUnique());
        assertEquals(2, amb.candidates().size());
        assertEquals(1, BannerFrames.resolve(f, "ganyu", true).index());
        var none = BannerFrames.resolve(f, "xyz", false);
        assertFalse(none.isUnique());
        assertTrue(none.candidates().isEmpty());
        // Out-of-range integer falls back to id search.
        assertEquals(0, BannerFrames.resolve(f, "1022", false).index());
        assertTrue(f.get(3).summary().startsWith("(unreadable"));
        assertEquals("1.1 Venti", f.get(0).summary());
    }
}
