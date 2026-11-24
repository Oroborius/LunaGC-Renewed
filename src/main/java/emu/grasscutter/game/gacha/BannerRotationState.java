package emu.grasscutter.game.gacha;

import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * Pure state machine for the data/Banners rotation: which frame is active, when the next automatic
 * rotation is due, and an optional temporary "pin" that freezes rotation on one frame.
 *
 * <p>Not thread-safe on its own: {@link GachaSystem} only touches it while holding its own monitor.
 * Kept free of any Grasscutter dependency (time is passed in) so it can be unit-tested.
 *
 * <p>All indexes are 0-based here; the command shows them 1-based.
 */
public final class BannerRotationState {
    /** Result of {@link #tick(long)}. */
    public enum TickResult {
        NONE,
        ROTATED,
        PIN_EXPIRED
    }

    private final int frameCount;
    private final int[] automaticFrames;
    private final long intervalMs;

    private int index;
    private long nextRotationAt;

    private boolean pinned;
    private long pinUntil; // 0 = no expiry (until unpin / restart)
    private int resumeIndex = -1; // frame that was active before the pin

    public BannerRotationState(int frameCount, long intervalMs, long now) {
        this(frameCount, IntStream.range(0, frameCount).toArray(), intervalMs, now);
    }

    BannerRotationState(int frameCount, int[] automaticFrames, long intervalMs, long now) {
        if (automaticFrames.length == 0)
            throw new IllegalArgumentException("At least one automatic banner frame is required.");
        this.frameCount = frameCount;
        this.automaticFrames = automaticFrames.clone();
        this.intervalMs = intervalMs;
        this.index = automaticFrames[0];
        this.nextRotationAt = now + intervalMs;
    }

    public int getFrameCount() {
        return frameCount;
    }

    public long getIntervalMs() {
        return intervalMs;
    }

    public int getIndex() {
        return index;
    }

    public boolean isPinned() {
        return pinned;
    }

    /** Pin expiry in epoch ms, or 0 when the pin never expires. Meaningless when not pinned. */
    public long getPinUntil() {
        return pinUntil;
    }

    /** Frame that rotation returns to when the pin ends, or -1 when not pinned. */
    public int getResumeIndex() {
        return pinned ? resumeIndex : -1;
    }

    /** Whether automatic rotation would ever change the frame (more than one frame). */
    public boolean rotates() {
        return automaticFrames.length > 1;
    }

    /**
     * When the currently shown banner set will next change on its own (epoch ms), or -1 if never
     * (indefinite pin, or a single frame).
     */
    public long getCurrentDeadline() {
        if (pinned) return pinUntil > 0 ? pinUntil : -1;
        return rotates() ? nextRotationAt : -1;
    }

    /**
     * Pins frame {@code frame}. Re-pinning while already pinned keeps the original resume point.
     *
     * @param durationMs pin length; {@code <= 0} pins until {@link #unpin} / restart.
     */
    public void pin(int frame, long durationMs, long now) {
        checkIndex(frame);
        if (!pinned) resumeIndex = index;
        pinned = true;
        index = frame;
        pinUntil = durationMs > 0 ? now + durationMs : 0;
    }

    /**
     * Ends the pin: rotation resumes on the frame that was active before the pin, which then gets a
     * full interval. Returns false if nothing was pinned.
     */
    public boolean unpin(long now) {
        if (!pinned) return false;
        pinned = false;
        index = resumeIndex >= 0 ? resumeIndex : index;
        resumeIndex = -1;
        pinUntil = 0;
        nextRotationAt = now + intervalMs;
        return true;
    }

    /**
     * Steps the rotation by {@code delta} frames (wrapping) from the frame currently shown. If a pin is
     * active it is dropped first. For a pin-only frame, stepping starts from the resume frame.
     * Resets the interval.
     */
    public void step(int delta, long now) {
        int position = Arrays.binarySearch(automaticFrames, index);
        if (position < 0) position = Arrays.binarySearch(automaticFrames, resumeIndex);
        unpin(now);
        index = automaticFrames[Math.floorMod((long) position + delta, automaticFrames.length)];
        nextRotationAt = now + intervalMs;
    }

    /** Called periodically; advances rotation or expires the pin when due. */
    public TickResult tick(long now) {
        if (pinned) {
            if (pinUntil > 0 && now >= pinUntil) {
                unpin(now);
                return TickResult.PIN_EXPIRED;
            }
            return TickResult.NONE;
        }
        if (rotates() && now >= nextRotationAt) {
            step(1, now);
            return TickResult.ROTATED;
        }
        return TickResult.NONE;
    }

    private void checkIndex(int frame) {
        if (frame < 0 || frame >= frameCount)
            throw new IndexOutOfBoundsException("frame " + frame + " not in 0.." + (frameCount - 1));
    }
}
