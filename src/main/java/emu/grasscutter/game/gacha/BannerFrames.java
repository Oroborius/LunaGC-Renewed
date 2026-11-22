package emu.grasscutter.game.gacha;

import java.util.*;

/**
 * Lightweight, immutable summaries of data/Banners rotation frames plus the matching logic used by
 * the {@code banner} command (find / pin by text). No Grasscutter dependencies, so it is testable.
 */
public final class BannerFrames {
    private BannerFrames() {}

    /** One banner inside a frame. */
    public record BannerInfo(int gachaType, String comment, int[] rateUp5, int[] rateUp4) {
        public BannerInfo {
            comment = comment == null ? "" : comment;
            rateUp5 = rateUp5 == null ? new int[0] : rateUp5;
            rateUp4 = rateUp4 == null ? new int[0] : rateUp4;
        }
    }

    /** One rotation frame (0-based index, path relative to data/Banners). */
    public record Frame(int index, String path, List<BannerInfo> banners, String error) {
        public Frame {
            banners = banners == null ? List.of() : List.copyOf(banners);
        }

        /** Short one-line summary: the comments of banners with 5-star rate-ups (or all comments). */
        public String summary() {
            if (error != null) return "(unreadable: " + error + ")";
            var parts = new ArrayList<String>();
            for (var b : banners) {
                if (b.rateUp5().length == 0) continue;
                parts.add(b.comment().isEmpty() ? "5*" + Arrays.toString(b.rateUp5()) : b.comment());
            }
            if (parts.isEmpty())
                for (var b : banners) if (!b.comment().isEmpty()) parts.add(b.comment());
            return parts.isEmpty() ? "(no comments)" : String.join(" | ", parts);
        }
    }

    /** Result of resolving a pin target. */
    public record Resolution(int index, List<Frame> candidates) {
        public boolean isUnique() {
            return index >= 0;
        }
    }

    /**
     * Maps an avatar id (10000037) to the short item id used in banner files (1037). Other ids are
     * returned unchanged.
     */
    public static int normalizeItemId(int id) {
        if (id >= 10_000_000 && id < 11_000_000) return id - 10_000_000 + 1000;
        return id;
    }

    private static boolean contains(int[] arr, int v) {
        for (int x : arr) if (x == v) return true;
        return false;
    }

    /**
     * Whether a frame matches a query: case-insensitive substring of any banner comment, or (if the
     * query is an integer) an id in rateUpItems5 / rateUpItems4 (avatar ids 100000xx accepted).
     */
    public static boolean matches(Frame frame, String query) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return false;
        Integer id = null;
        try {
            id = normalizeItemId(Integer.parseInt(q));
        } catch (NumberFormatException ignored) {
        }
        for (var b : frame.banners()) {
            if (b.comment().toLowerCase(Locale.ROOT).contains(q)) return true;
            if (id != null && (contains(b.rateUp5(), id) || contains(b.rateUp4(), id))) return true;
        }
        return false;
    }

    public static List<Frame> find(List<Frame> frames, String query) {
        var out = new ArrayList<Frame>();
        for (var f : frames) if (matches(f, query)) out.add(f);
        return out;
    }

    private static String normPath(String p) {
        return p.replace('\\', '/').trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Resolves a pin target: a 1-based index (1..N), an exact relative path (case-insensitive,
     * either slash), or a find query. Returns a unique index (0-based) or the list of candidates
     * (empty = nothing matched). With {@code first}, the first of several matches is chosen.
     */
    public static Resolution resolve(List<Frame> frames, String target, boolean first) {
        String t = target.trim();
        try {
            int n = Integer.parseInt(t);
            if (n >= 1 && n <= frames.size()) return new Resolution(n - 1, List.of(frames.get(n - 1)));
        } catch (NumberFormatException ignored) {
        }
        String np = normPath(t);
        for (var f : frames) if (normPath(f.path()).equals(np)) return new Resolution(f.index(), List.of(f));
        // Also accept a bare file name if it is unique (e.g. "Banners3.6.2.json").
        var byName = new ArrayList<Frame>();
        for (var f : frames) {
            String p = normPath(f.path());
            if (p.endsWith("/" + np)) byName.add(f);
        }
        if (byName.size() == 1) return new Resolution(byName.get(0).index(), byName);

        var found = find(frames, t);
        if (found.size() == 1 || (first && !found.isEmpty()))
            return new Resolution(found.get(0).index(), found);
        return new Resolution(-1, found);
    }
}
