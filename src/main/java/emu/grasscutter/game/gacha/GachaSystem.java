package emu.grasscutter.game.gacha;

import static emu.grasscutter.config.Configuration.GAME_OPTIONS;

import com.sun.nio.file.SensitivityWatchEventModifier;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.data.*;
import emu.grasscutter.data.common.ItemParamData;
import emu.grasscutter.data.excels.ItemData;
import emu.grasscutter.database.DatabaseHelper;
import emu.grasscutter.game.gacha.GachaBanner.BannerType;
import emu.grasscutter.game.inventory.*;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.props.WatcherTriggerType;
import emu.grasscutter.game.systems.InventorySystem;
import emu.grasscutter.net.proto.GachaItemOuterClass.GachaItem;
import emu.grasscutter.net.proto.GachaTransferItemOuterClass.GachaTransferItem;
import emu.grasscutter.net.proto.GetGachaInfoRspOuterClass.GetGachaInfoRsp;
import emu.grasscutter.net.proto.ItemParamOuterClass.ItemParam;
import emu.grasscutter.net.proto.RetcodeOuterClass.Retcode;
import emu.grasscutter.server.event.player.PlayerWishEvent;
import emu.grasscutter.server.game.*;
import emu.grasscutter.server.packet.send.PacketDoGachaRsp;
import emu.grasscutter.server.packet.send.PacketGachaWishRsp;
import emu.grasscutter.utils.*;
import it.unimi.dsi.fastutil.ints.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.greenrobot.eventbus.Subscribe;

public class GachaSystem extends BaseGameSystem {
    private static final int starglitterId = 221;
    private static final int stardustId = 222;
    private static final int NOELLE_AVATAR_ITEM_ID = 1034;

    // How long each banner set stays active when rotating through a data/Banners/ folder.
    private static final long BANNER_ROTATION_INTERVAL_MS = 5 * 60_000L; // 5 minutes
    // How often the rotation task checks whether a rotation / pin expiry is due.
    private static final long BANNER_ROTATION_TICK_MS = 5_000L;
    private static final Set<String> BANNER_FILE_EXTENSIONS = Set.of("json", "tsj", "tsv");

    private final Int2ObjectMap<GachaBanner> gachaBanners;
    private WatchService watchService;

    // Rotation support: if data/Banners is a directory, every banner file inside it is treated as one
    // "frame" that becomes the active banner set for BANNER_ROTATION_INTERVAL_MS before moving on to
    // the next, looping. The `banner` command can pin a frame temporarily or step manually.
    // If data/Banners is not a directory, the legacy single data/Banners.json (or .tsj/.tsv) file
    // is used exactly as before (rotation == null).
    // All rotation state is guarded by this GachaSystem's monitor (same lock as load()/doPulls()).
    private final List<Path> rotationFrames = new ArrayList<>();
    private BannerRotationState rotation;
    private ScheduledExecutorService rotationExecutor;

    // Parsed summaries of frame files for `banner list/find` (guarded by frameCache itself, never
    // parsed while holding the GachaSystem monitor).
    private final Map<Path, CachedFrame> frameCache = new HashMap<>();

    private record CachedFrame(long lastModified, BannerFrames.Frame frame) {}

    // SB-06: rotation frames reuse scheduleIds (1/2/3/4/803...), so after a swap the same id can
    // point at a different banner. Remember, per player uid, which banner object each scheduleId
    // meant in the last GetGachaInfoRsp we sent, and refuse a pull whose scheduleId now resolves
    // to a banner with different content. Guarded by this GachaSystem's monitor (createProto and
    // doPulls are synchronized). Not persisted; no entry -> no check (old behaviour).
    private final Int2ObjectMap<Int2ObjectMap<GachaBanner>> shownBanners =
            new Int2ObjectOpenHashMap<>();

    /** Snapshot of the rotation state for the `banner status` command. */
    public record RotationStatus(
            boolean enabled,
            int frameCount,
            int index,
            String path,
            boolean pinned,
            long pinUntil,
            int resumeIndex,
            long nextChangeAt,
            long intervalMs) {}

    public GachaSystem(GameServer server) {
        super(server);
        this.gachaBanners = new Int2ObjectOpenHashMap<>();
        this.discoverBannerRotation();
        this.load();
        this.startWatcher(server);
        this.startBannerRotation();
    }

    public Int2ObjectMap<GachaBanner> getGachaBanners() {
        return gachaBanners;
    }

    public int randomRange(int min, int max) { // Both are inclusive
        return ThreadLocalRandom.current().nextInt(max - min + 1) + min;
    }

    public int getRandom(int[] array) {
        return array[randomRange(0, array.length - 1)];
    }

    public synchronized void load() {
        int autoScheduleId = 1000;
        int autoSortId = 9000;
        // When rotating, stamp non-permanent banners with the real deadline (next rotation, or pin
        // expiry) so the client's "time left" countdown matches when this set actually gets swapped
        // out. An indefinite pin keeps whatever endTime is in the JSON.
        long deadline = rotation != null ? rotation.getCurrentDeadline() : -1;
        int rotationEndTime = (int) (deadline / 1000L);
        try {
            var banners = loadCurrentBannerSet();
            if (!banners.isEmpty()) {
                var loaded = new Int2ObjectOpenHashMap<GachaBanner>();
                for (var banner : banners) {
                    banner.onLoad();
                    if (deadline > 0
                            && banner.getBannerType() != BannerType.STANDARD
                            && banner.getBannerType() != BannerType.BEGINNER) {
                        banner.setEndTime(rotationEndTime);
                    }
                    if (banner.isDeprecated()) {
                        Grasscutter.getLogger()
                                .error(
                                        "A Banner has not been loaded because it contains one or more deprecated fields. Remove the fields mentioned above and reload.");
                    } else if (banner.isDisabled()) {
                        Grasscutter.getLogger().trace("A Banner has not been loaded because it is disabled.");
                    } else {
                        if (banner.scheduleId < 0) banner.scheduleId = autoScheduleId++;
                        if (banner.sortId < 0) banner.sortId = autoSortId--;
                        loaded.put(banner.scheduleId, banner);
                    }
                }
                // Swap in one go so readers never see a half-filled map for long.
                getGachaBanners().clear();
                getGachaBanners().putAll(loaded);
                Grasscutter.getLogger().debug("Banners successfully loaded.");
            } else {
                Grasscutter.getLogger().error("Unable to load banners. Banners size is 0.");
            }
        } catch (Exception e) {
            Grasscutter.getLogger().error("Unable to load banners.", e);
        }
    }

    /**
     * Scans data/Banners for a rotation setup. If it exists and is a directory, EVERY banner file
     * found underneath it (.json/.tsj/.tsv, at any depth) becomes its own rotation "frame" — each
     * file is expected to be a complete, self-contained banner set (its own standard wish, beginner
     * banner, event/weapon banners, etc.), exactly like a normal data/Banners.json would be. Files
     * are never merged together, since two files can legitimately reuse the same scheduleId for
     * different points in time and merging them would silently overwrite one banner with another.
     *
     * <p>Sub-folders can organize and name files (e.g. grouping "Banners-1.json" /
     * "Banners-2.json" for a given version under a "5.6 Banners" folder) — they don't change how
     * the files behave, they just help keep otherwise-identically-named files apart.
     *
     * <p>Frames are ordered with a natural, path-aware sort (so "Banners2.json" sorts before
     * "Banners10.json", and "5.2 Banners/..." sorts before "5.10 Banners/...") so sensibly-named
     * files/folders rotate in a predictable order. If data/Banners doesn't exist or isn't a
     * directory, rotation is disabled and the legacy single data/Banners.json (or .tsj/.tsv) file
     * is used, unchanged from before.
     */
    private synchronized void discoverBannerRotation() {
        rotationFrames.clear();
        rotation = null;

        Path bannersDir = getBannersDir();
        if (!Files.isDirectory(bannersDir)) {
            return; // No folder present -> legacy single-file mode.
        }

        List<Path> frames = new ArrayList<>();
        try (var walk = Files.walk(bannersDir)) {
            walk.filter(GachaSystem::isBannerFile)
                    .sorted((a, b) -> naturalCompare(bannersDir.relativize(a), bannersDir.relativize(b)))
                    .forEach(frames::add);
        } catch (IOException e) {
            Grasscutter.getLogger().error("Unable to scan data/Banners for a rotation setup.", e);
            return;
        }

        if (frames.isEmpty()) {
            Grasscutter.getLogger()
                    .warn(
                            "data/Banners exists but contains no banner files (.json/.tsj/.tsv). Falling back"
                                    + " to data/Banners.json.");
            return;
        }

        Path pinOnlyDir = bannersDir.resolve("pin-only");
        int[] automaticFrames = java.util.stream.IntStream.range(0, frames.size())
                .filter(index -> !frames.get(index).startsWith(pinOnlyDir))
                .toArray();
        if (automaticFrames.length == 0) {
            Grasscutter.getLogger().warn("No automatic banner sets found. Falling back to data/Banners.json.");
            return;
        }
        rotationFrames.addAll(frames);
        rotation = new BannerRotationState(
                frames.size(), automaticFrames, BANNER_ROTATION_INTERVAL_MS, System.currentTimeMillis());
        Grasscutter.getLogger()
                .info(
                        "Gacha banner rotation enabled: found {} banner set(s) in data/Banners, {}"
                                + " second(s) each.",
                        rotationFrames.size(),
                        BANNER_ROTATION_INTERVAL_MS / 1000L);
    }

    /**
     * Starts the background task that checks every BANNER_ROTATION_TICK_MS whether the rotation
     * should advance or a pin has expired.
     */
    private synchronized void startBannerRotation() {
        if (rotation == null || this.rotationExecutor != null) {
            return; // Legacy single-file mode, or already running.
        }
        this.rotationExecutor =
                Executors.newSingleThreadScheduledExecutor(
                        runnable -> {
                            Thread thread = new Thread(runnable, "Gacha-Banner-Rotation");
                            thread.setDaemon(true);
                            return thread;
                        });
        this.rotationExecutor.scheduleAtFixedRate(
                this::rotationTick,
                BANNER_ROTATION_TICK_MS,
                BANNER_ROTATION_TICK_MS,
                TimeUnit.MILLISECONDS);
    }

    private void rotationTick() {
        // Never let an exception escape: it would silently cancel all future runs of this task.
        try {
            synchronized (this) {
                if (rotation == null) return;
                switch (rotation.tick(System.currentTimeMillis())) {
                    case ROTATED -> this.load();
                    case PIN_EXPIRED -> {
                        Grasscutter.getLogger()
                                .info(
                                        "[Gacha] Banner pin expired, rotation resumes at set {}/{}: {}",
                                        rotation.getIndex() + 1,
                                        rotationFrames.size(),
                                        relativeFramePath(rotationFrames.get(rotation.getIndex())));
                        this.load();
                    }
                    case NONE -> {}
                }
            }
        } catch (Throwable t) {
            Grasscutter.getLogger().error("Failed to rotate gacha banners.", t);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Banner control API (used by the `banner` command). All of it is synchronized on this
    // GachaSystem, like load() and the rotation task.
    // ---------------------------------------------------------------------------------------------

    public static Path getBannersDir() {
        return FileUtils.getDataUserPath("Banners");
    }

    public static String relativeFramePath(Path frame) {
        return getBannersDir().relativize(frame).toString().replace('\\', '/');
    }

    public synchronized boolean isRotationEnabled() {
        return rotation != null;
    }

    public synchronized RotationStatus getRotationStatus() {
        if (rotation == null) return new RotationStatus(false, 0, -1, null, false, 0, -1, -1, 0);
        int idx = rotation.getIndex();
        return new RotationStatus(
                true,
                rotationFrames.size(),
                idx,
                relativeFramePath(rotationFrames.get(idx)),
                rotation.isPinned(),
                rotation.getPinUntil(),
                rotation.getResumeIndex(),
                rotation.getCurrentDeadline(),
                rotation.getIntervalMs());
    }

    /** Snapshot of the currently loaded banners, sorted by gachaType then scheduleId. */
    public synchronized List<GachaBanner> getActiveBanners() {
        var list = new ArrayList<>(gachaBanners.values());
        list.sort(
                Comparator.comparingInt(GachaBanner::getGachaType)
                        .thenComparingInt(GachaBanner::getScheduleId));
        return list;
    }

    /**
     * Summaries of every rotation frame (empty in legacy single-file mode). Files are parsed outside
     * the GachaSystem lock and cached by modification time.
     */
    public List<BannerFrames.Frame> getFrameSummaries() {
        List<Path> frames;
        synchronized (this) {
            frames = new ArrayList<>(rotationFrames);
        }
        var out = new ArrayList<BannerFrames.Frame>(frames.size());
        synchronized (frameCache) {
            for (int i = 0; i < frames.size(); i++) out.add(summarizeFrame(i, frames.get(i)));
        }
        return out;
    }

    private BannerFrames.Frame summarizeFrame(int index, Path path) {
        long mtime;
        try {
            mtime = Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            mtime = -1;
        }
        var cached = frameCache.get(path);
        if (cached != null && cached.lastModified() == mtime && cached.frame().index() == index)
            return cached.frame();
        BannerFrames.Frame frame;
        try {
            var infos = new ArrayList<BannerFrames.BannerInfo>();
            for (var b : loadBannersFromFile(path)) {
                int type = b.getGachaType() > 0 ? b.getGachaType() : b.getBannerType().gachaType;
                infos.add(
                        new BannerFrames.BannerInfo(
                                type, b.getComment(), b.getRateUpItems5(), b.getRateUpItems4()));
            }
            frame = new BannerFrames.Frame(index, relativeFramePath(path), infos, null);
        } catch (Exception e) {
            frame =
                    new BannerFrames.Frame(
                            index, relativeFramePath(path), List.of(), e.getClass().getSimpleName());
        }
        frameCache.put(path, new CachedFrame(mtime, frame));
        return frame;
    }

    /**
     * Pins rotation frame {@code index} (0-based) for {@code durationMs} ({@code <= 0}: until unpin
     * or restart) and loads it immediately.
     */
    public synchronized void pinFrame(int index, long durationMs) {
        if (rotation == null) throw new IllegalStateException("Banner rotation is not enabled.");
        rotation.pin(index, durationMs, System.currentTimeMillis());
        Grasscutter.getLogger()
                .info(
                        "[Gacha] Pinned banner set {}/{}: {} ({})",
                        index + 1,
                        rotationFrames.size(),
                        relativeFramePath(rotationFrames.get(index)),
                        durationMs > 0 ? (durationMs / 60_000L) + " min" : "until unpin/restart");
        this.load();
    }

    /** Ends a pin and resumes rotation on the frame that was active before. False if not pinned. */
    public synchronized boolean unpinFrame() {
        if (rotation == null || !rotation.unpin(System.currentTimeMillis())) return false;
        Grasscutter.getLogger()
                .info(
                        "[Gacha] Banner pin removed, rotation resumes at set {}/{}: {}",
                        rotation.getIndex() + 1,
                        rotationFrames.size(),
                        relativeFramePath(rotationFrames.get(rotation.getIndex())));
        this.load();
        return true;
    }

    /** Steps the rotation by {@code delta} frames (unpinning first) and loads the new frame. */
    public synchronized void stepFrame(int delta) {
        if (rotation == null) throw new IllegalStateException("Banner rotation is not enabled.");
        rotation.step(delta, System.currentTimeMillis());
        this.load();
    }

    /** Returns the banner list that should currently be active (rotation frame, or legacy file). */
    private List<GachaBanner> loadCurrentBannerSet() throws IOException {
        if (rotation == null) {
            return DataLoader.loadTableToList("Banners", GachaBanner.class);
        }

        Path frame = rotationFrames.get(rotation.getIndex());
        List<GachaBanner> banners = loadBannersFromFile(frame);

        Grasscutter.getLogger()
                .info(
                        "[Gacha] Active banner set {}/{}: {}{}",
                        rotation.getIndex() + 1,
                        rotationFrames.size(),
                        relativeFramePath(frame),
                        rotation.isPinned() ? " (pinned)" : "");
        return banners;
    }

    private static List<GachaBanner> loadBannersFromFile(Path path) throws IOException {
        return switch (FileUtils.getFileExtension(path)) {
            case "json" -> JsonUtils.loadToList(path, GachaBanner.class);
            case "tsj" -> TsvUtils.loadTsjToListSetField(path, GachaBanner.class);
            case "tsv" -> TsvUtils.loadTsvToListSetField(path, GachaBanner.class);
            default -> new ArrayList<>();
        };
    }

    private static boolean isBannerFile(Path path) {
        return Files.isRegularFile(path) && BANNER_FILE_EXTENSIONS.contains(FileUtils.getFileExtension(path));
    }

    /**
     * Natural-order compare for relative paths, component by component, so "Banners2.json" sorts
     * before "Banners10.json" and "5.2 Banners/..." sorts before "5.10 Banners/...".
     */
    private static int naturalCompare(Path a, Path b) {
        var ai = a.iterator();
        var bi = b.iterator();
        while (ai.hasNext() && bi.hasNext()) {
            int cmp = naturalCompare(ai.next().toString(), bi.next().toString());
            if (cmp != 0) return cmp;
        }
        return Boolean.compare(ai.hasNext(), bi.hasNext());
    }

    private static int naturalCompare(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i);
            char cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int startI = i, startJ = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                String numA = a.substring(startI, i).replaceFirst("^0+(?=\\d)", "");
                String numB = b.substring(startJ, j).replaceFirst("^0+(?=\\d)", "");
                if (numA.length() != numB.length()) return numA.length() - numB.length();
                int cmp = numA.compareTo(numB);
                if (cmp != 0) return cmp;
            } else {
                if (ca != cb) return ca - cb;
                i++;
                j++;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }

    private synchronized int[] removeC6FromPool(int[] itemPool, Player player) {
        IntList temp = new IntArrayList();
        for (int itemId : itemPool) {
            if (InventorySystem.checkPlayerAvatarConstellationLevel(player, itemId) < 6) {
                temp.add(itemId);
            }
        }
        return temp.toIntArray();
    }

    private synchronized int drawRoulette(int[] weights, int cutoff) {
        // This follows the logic laid out in issue #183
        // Simple weighted selection with an upper bound for the roll that cuts off trailing entries
        // All weights must be >= 0
        int total = 0;
        for (int weight : weights) {
            if (weight < 0) {
                throw new IllegalArgumentException("Weights must be non-negative!");
            }
            total += weight;
        }
        int roll = ThreadLocalRandom.current().nextInt((total < cutoff) ? total : cutoff);
        int subTotal = 0;
        for (int i = 0; i < weights.length; i++) {
            subTotal += weights[i];
            if (roll < subTotal) {
                return i;
            }
        }
        // throw new IllegalStateException();
        return 0; // This should only be reachable if total==0
    }

    private synchronized int doFallbackRarePull(
            int[] fallback1,
            int[] fallback2,
            int rarity,
            GachaBanner banner,
            PlayerGachaBannerInfo gachaInfo) {
        if (fallback1.length < 1) {
            if (fallback2.length < 1) {
                return getRandom(
                        (rarity == 5)
                                ? GachaBanner.DEFAULT_FALLBACK_ITEMS_5_POOL_2
                                : GachaBanner.DEFAULT_FALLBACK_ITEMS_4_POOL_2);
            } else {
                return getRandom(fallback2);
            }
        } else if (fallback2.length < 1) {
            return getRandom(fallback1);
        } else { // Both pools are possible, use the pool balancer
            int pityPool1 = banner.getPoolBalanceWeight(rarity, gachaInfo.getPityPool(rarity, 1));
            int pityPool2 = banner.getPoolBalanceWeight(rarity, gachaInfo.getPityPool(rarity, 2));
            int chosenPool =
                    switch ((pityPool1 >= pityPool2)
                            ? 1
                            : 0) { // Larger weight must come first for the hard cutoff to function correctly
                        case 1 -> 1 + drawRoulette(new int[] {pityPool1, pityPool2}, 10000);
                        default -> 2 - drawRoulette(new int[] {pityPool2, pityPool1}, 10000);
                    };
            return switch (chosenPool) {
                case 1:
                    gachaInfo.setPityPool(rarity, 1, 0);
                    yield getRandom(fallback1);
                default:
                    gachaInfo.setPityPool(rarity, 2, 0);
                    yield getRandom(fallback2);
            };
        }
    }

    private synchronized int doRarePull(
            int[] featured,
            int[] fallback1,
            int[] fallback2,
            int rarity,
            GachaBanner banner,
            PlayerGachaBannerInfo gachaInfo) {
        int itemId = 0;
        boolean epitomized =
                (banner.hasEpitomized()) && (rarity == 5) && (gachaInfo.getWishItemId() != 0);
        boolean pityEpitomized =
                (gachaInfo.getFailedChosenItemPulls()
                        >= banner.getWishMaxProgress()); // Maximum fate points reached
        boolean pityFeatured =
                (gachaInfo.getFailedFeaturedItemPulls(rarity) >= 1); // Lost previous coinflip
        boolean rollFeatured =
                (this.randomRange(1, 100) <= banner.getEventChance(rarity)); // Won this coinflip
        boolean pullFeatured = pityFeatured || rollFeatured;

        if (epitomized && pityEpitomized) { // Auto pick item when epitomized points reached
            gachaInfo.setFailedFeaturedItemPulls(
                    rarity, 0); // Epitomized item will always be a featured one
            itemId = gachaInfo.getWishItemId();
        } else {
            if (pullFeatured && (featured.length > 0)) {
                gachaInfo.setFailedFeaturedItemPulls(rarity, 0);
                itemId = getRandom(featured);
            } else {
                gachaInfo.addFailedFeaturedItemPulls(
                        rarity,
                        1); // This could be moved into doFallbackRarePull but having it here makes it clearer
                itemId = doFallbackRarePull(fallback1, fallback2, rarity, banner, gachaInfo);
            }
        }

        if (epitomized) {
            if (itemId == gachaInfo.getWishItemId()) { // Reset epitomized points when got wished item
                gachaInfo.setFailedChosenItemPulls(0);
            } else { // Add epitomized points if not get wished item
                gachaInfo.addFailedChosenItemPulls(1);
            }
        }
        return itemId;
    }

    private int doChronicledFiveStarPull(GachaBanner banner, PlayerGachaBannerInfo state) {
        int target = state.getWishItemId();
        if (state.getFailedChosenItemPulls() >= banner.getWishMaxProgress()
                || randomRange(1, 100) <= banner.getEventChance(5)) {
            state.setFailedChosenItemPulls(0);
            return target;
        }

        int[] pool = Arrays.stream(banner.getFallbackItems5Pool1())
                .anyMatch(id -> id == target)
                ? banner.getFallbackItems5Pool1()
                : banner.getFallbackItems5Pool2();
        int[] alternatives = Arrays.stream(pool).filter(id -> id != target).toArray();
        state.setFailedChosenItemPulls(alternatives.length == 0 ? 0 : 1);
        return alternatives.length == 0 ? target : getRandom(alternatives);
    }

    public synchronized void selectWishItem(Player player, int type, int schedule, int target) {
        var banner = getGachaBanners().get(schedule);
        var shown = shownBanners.get(player.getUid());
        long now = System.currentTimeMillis() / 1000L;
        if (banner == null || banner.getGachaType() != type || !banner.hasEpitomized()
                || now < banner.getBeginTime() || now > banner.getEndTime()
                || (shown != null && !isSameBanner(shown.get(schedule), banner))) {
            player.sendPacket(new PacketGachaWishRsp(type, schedule, 0, 0, 0,
                    Retcode.RET_GACHA_SCHEDULE_NOT_MATCH));
            return;
        }

        var state = player.getGachaInfo().getBannerInfo(banner, player.getUid());
        if (banner.getBannerType() == BannerType.CHRONICLE) state.useWishSchedule(schedule);
        Retcode result = Retcode.RET_SUCC;
        if (target != 0 && Arrays.stream(banner.getRateUpItems5()).noneMatch(id -> id == target)) {
            result = Retcode.RET_GACHA_WISH_INVALID_ITEM;
        } else if (target == state.getWishItemId() && target != 0) {
            result = Retcode.RET_GACHA_WISH_SAME_ITEM;
        } else {
            state.setWishItemId(target);
            state.setFailedChosenItemPulls(0);
        }
        player.sendPacket(new PacketGachaWishRsp(type, schedule, state.getWishItemId(),
                state.getFailedChosenItemPulls(), banner.getWishMaxProgress(), result));
    }

    private synchronized int doPull(
            GachaBanner banner, PlayerGachaBannerInfo gachaInfo, BannerPools pools) {
        // Pre-increment all pity pools (yes this makes all calculations assume 1-indexed pity)
        gachaInfo.incPityAll();

        int[] weights = {
            banner.getWeight(5, gachaInfo.getPity5()), banner.getWeight(4, gachaInfo.getPity4()), 10000
        };
        int levelWon = 5 - drawRoulette(weights, 10000);

        return switch (levelWon) {
            case 5:
                gachaInfo.setPity5(0);
                if (banner.getBannerType() == BannerType.CHRONICLE) {
                    gachaInfo.setPity4(0);
                    yield doChronicledFiveStarPull(banner, gachaInfo);
                }
                yield doRarePull(
                        pools.rateUpItems5,
                        pools.fallbackItems5Pool1,
                        pools.fallbackItems5Pool2,
                        5,
                        banner,
                        gachaInfo);
            case 4:
                gachaInfo.setPity4(0);
                yield doRarePull(
                        pools.rateUpItems4,
                        pools.fallbackItems4Pool1,
                        pools.fallbackItems4Pool2,
                        4,
                        banner,
                        gachaInfo);
            default:
                yield getRandom(banner.getFallbackItems3());
        };
    }

    public synchronized void doPulls(Player player, int scheduleId, int times) {
        // Sanity check
        if (times != 10 && times != 1) {
            player.sendPacket(new PacketDoGachaRsp(Retcode.RET_GACHA_INVALID_TIMES));
            return;
        }
        Inventory inventory = player.getInventory();
        if (inventory.getInventoryTab(ItemType.ITEM_WEAPON).getSize() + times
                > inventory.getInventoryTab(ItemType.ITEM_WEAPON).getMaxCapacity()) {
            player.sendPacket(new PacketDoGachaRsp(Retcode.RET_ITEM_EXCEED_LIMIT));
            return;
        }

        // Get banner
        GachaBanner banner = this.getGachaBanners().get(scheduleId);
        if (banner == null) {
            player.sendPacket(new PacketDoGachaRsp());
            return;
        }

        if (!isBannerAvailable(banner, System.currentTimeMillis() / 1000L)) {
            player.sendPacket(new PacketDoGachaRsp(Retcode.RET_GACHA_INAVAILABLE));
            return;
        }

        // SB-06: refuse a pull on a banner that rotated away while the wish screen was open,
        // instead of silently pulling on whatever banner now uses this scheduleId.
        var shown = this.shownBanners.get(player.getUid());
        if (shown != null && !isSameBanner(shown.get(scheduleId), banner)) {
            Grasscutter.getLogger()
                    .info(
                            "[Gacha] Refused pull by {} on scheduleId {}: the banners rotated since the"
                                    + " wish screen was opened.",
                            player.getUid(),
                            scheduleId);
            player.sendPacket(new PacketDoGachaRsp(Retcode.RET_GACHA_SCHEDULE_NOT_MATCH));
            player.dropMessage(
                    "The banners have just changed, so this wish was cancelled and nothing was"
                            + " spent. Reopen the wish screen to see the new banners.");
            // Refuse only once per change: the player has now been told, so a repeated wish
            // goes to the current banner (no lock-out if the client does not refresh).
            shown.put(scheduleId, banner);
            return;
        }

        // Check against total limit
        PlayerGachaBannerInfo gachaInfo = player.getGachaInfo().getBannerInfo(banner, player.getUid());
        if (banner.getBannerType() == BannerType.CHRONICLE) {
            gachaInfo.useWishSchedule(scheduleId);
            int target = gachaInfo.getWishItemId();
            if (target == 0 || Arrays.stream(banner.getRateUpItems5()).noneMatch(id -> id == target)) {
                player.sendPacket(new PacketDoGachaRsp(Retcode.RET_GACHA_WISH_IS_NEEDED_BEFORE_GACHA));
                return;
            }
        }
        // Call pre-PlayerWishEvent.
        var event =
                new PlayerWishEvent(
                        player,
                        banner,
                        times,
                        new PlayerWishEvent.Pity(
                                gachaInfo.getPity5(),
                                gachaInfo.getPity4(),
                                gachaInfo.getFailedFeaturedItemPulls(4) > 0,
                                banner.hasEpitomized()
                                        ? gachaInfo.getFailedChosenItemPulls() >= banner.getWishMaxProgress()
                                        : gachaInfo.getFailedFeaturedItemPulls(5) > 0));
        if (!event.call()) {
            player.sendPacket(new PacketDoGachaRsp(Retcode.RET_SVR_ERROR));
            return;
        }

        // Set properties.
        banner = event.getBanner();
        times = event.getWishCount();

        int gachaTimesLimit = banner.getGachaTimesLimit();
        if (gachaTimesLimit != Integer.MAX_VALUE
                && (gachaInfo.getTotalPulls() + times) > gachaTimesLimit) {
            player.sendPacket(new PacketDoGachaRsp(Retcode.RET_GACHA_TIMES_LIMIT));
            return;
        }

        // Spend currency
        ItemParamData cost = banner.getCost(times);
        if (cost.getCount() > 0 && !inventory.payItem(cost)) {
            player.sendPacket(new PacketDoGachaRsp(Retcode.RET_GACHA_COST_ITEM_NOT_ENOUGH));
            return;
        }

        boolean guaranteeNoelle = banner.isBeginnerBanner() && gachaInfo.getTotalPulls() == 0 && times == 10;

        // Add to character
        gachaInfo.addTotalPulls(times);
        BannerPools pools = new BannerPools(banner);
        List<GachaItem> list = new ArrayList<>();
        int stardust = 0, starglitter = 0;

        if (banner.isRemoveC6FromPool()) { // The ultimate form of pity (non-vanilla)
            pools.rateUpItems4 = removeC6FromPool(pools.rateUpItems4, player);
            pools.rateUpItems5 = removeC6FromPool(pools.rateUpItems5, player);
            pools.fallbackItems4Pool1 = removeC6FromPool(pools.fallbackItems4Pool1, player);
            pools.fallbackItems4Pool2 = removeC6FromPool(pools.fallbackItems4Pool2, player);
            pools.fallbackItems5Pool1 = removeC6FromPool(pools.fallbackItems5Pool1, player);
            pools.fallbackItems5Pool2 = removeC6FromPool(pools.fallbackItems5Pool2, player);
        }

        var items = new ArrayList<PlayerWishEvent.WishCompute>();
        // Rewards are delivered after the batch, so count character copies as they are rolled.
        var rolledCharacters = new Int2IntOpenHashMap();
        for (int i = 0; i < times; i++) {
            int itemId;
            if (guaranteeNoelle && i == times - 1) {
                gachaInfo.incPityAll();
                gachaInfo.setPity4(0);
                gachaInfo.setFailedFeaturedItemPulls(4, 0);
                itemId = NOELLE_AVATAR_ITEM_ID;
            } else {
                itemId = doPull(banner, gachaInfo, pools);
                if (itemId == NOELLE_AVATAR_ITEM_ID) guaranteeNoelle = false;
            }
            ItemData itemData = GameData.getItemDataMap().get(itemId);
            if (itemData == null) {
                continue; // Maybe we should bail out if an item fails instead of rolling the rest?
            }

            // Write gacha record
            GachaRecord gachaRecord = new GachaRecord(itemId, player.getUid(), banner.getGachaType());
            DatabaseHelper.saveGachaRecord(gachaRecord);

            // Create gacha item
            GachaItem.Builder gachaItem = GachaItem.newBuilder();
            int addStardust = 0, addStarglitter = 0;
            boolean isTransferItem = false;

            // Const check
            int constellation = InventorySystem.checkPlayerAvatarConstellationLevel(player, itemId);
            if (constellation >= -1) {
                int earlierCopies = rolledCharacters.addTo(itemId, 1);
                constellation += earlierCopies;
            }
            switch (constellation) {
                case -2: // Is weapon
                    switch (itemData.getRankLevel()) {
                        case 5 -> addStarglitter = 10;
                        case 4 -> addStarglitter = 2;
                        default -> addStardust = 15;
                    }
                    break;
                case -1: // New character
                    gachaItem.setIsGachaItemNew(true);
                    break;
                default:
                    if (constellation >= 6) { // C6, give consolation starglitter
                        addStarglitter = (itemData.getRankLevel() == 5) ? 25 : 5;
                    } else { // C0-C5, give constellation item
                        if (banner.isRemoveC6FromPool()
                                && constellation
                                        == 5) { // New C6, remove it from the pools so we don't get C7 in a 10pull
                            pools.removeFromAllPools(new int[] {itemId});
                        }
                        addStarglitter = (itemData.getRankLevel() == 5) ? 10 : 2;
                        int avatarId = InventorySystem.resolveAvatarRewardId(itemId);
                        var ownedAvatar = player.getAvatars().getAvatarById(avatarId);
                        var depot = ownedAvatar == null
                                ? GameData.getAvatarDataMap().get(avatarId).getSkillDepot()
                                : ownedAvatar.getSkillDepot();
                        int constItemId = depot == null ? 0 : depot.getTalentCostItemId();
                        if (constItemId > 0 && GameData.getItemDataMap().containsKey(constItemId)) {
                            boolean newConstItem =
                                    inventory.getInventoryTab(ItemType.ITEM_MATERIAL).getItemById(constItemId) == null;
                            gachaItem.addTransferItems(
                                    GachaTransferItem.newBuilder()
                                            .setItem(ItemParam.newBuilder().setItemId(constItemId).setCount(1))
                                            .setIsTransferItemNew(newConstItem));
                        }
                    }
                    isTransferItem = true;
                    break;
            }

            // Create item
            GameItem item = new GameItem(itemData);
            items.add(
                    new PlayerWishEvent.WishCompute(
                            item, gachaItem, addStardust, addStarglitter, isTransferItem));
        }

        // Call post-PlayerWishEvent.
        event.finish(items.stream().map(PlayerWishEvent.WishCompute::getItem).toList());

        var eventItems = event.getReceivedItems();
        for (var i = 0; i < items.size(); i++) {
            var compute = items.get(i);
            var gameItem = eventItems.get(i);
            var gachaItem = compute.getGacha();

            gachaItem.setGachaItem(gameItem.toItemParam());
            inventory.addItem(gameItem);

            stardust += compute.getAddStardust();
            starglitter += compute.getAddStarglitter();

            if (compute.getAddStardust() > 0) {
                gachaItem.addTokenItemList(
                        ItemParam.newBuilder().setItemId(stardustId).setCount(compute.getAddStardust()));
            }
            if (compute.getAddStarglitter() > 0) {
                ItemParam starglitterParam =
                        ItemParam.newBuilder()
                                .setItemId(starglitterId)
                                .setCount(compute.getAddStarglitter())
                                .build();
                if (compute.isTransferItem()) {
                    gachaItem.addTransferItems(GachaTransferItem.newBuilder().setItem(starglitterParam));
                }
                gachaItem.addTokenItemList(starglitterParam);
            }

            list.add(gachaItem.build());
        }

        // Add stardust/starglitter
        if (stardust > 0) {
            inventory.addItem(stardustId, stardust);
        }
        if (starglitter > 0) {
            inventory.addItem(starglitterId, starglitter);
        }

        // Packets
        player.sendPacket(new PacketDoGachaRsp(banner, list, gachaInfo));

        // Battle Pass trigger
        player.getBattlePassManager().triggerMission(WatcherTriggerType.TRIGGER_GACHA_NUM, 0, times);
    }

    private synchronized void startWatcher(GameServer server) {
        if (this.watchService == null) {
            try {
                this.watchService = FileSystems.getDefault().newWatchService();
                FileUtils.getDataUserPath("")
                        .register(
                                watchService,
                                new WatchEvent.Kind[] {StandardWatchEventKinds.ENTRY_MODIFY},
                                SensitivityWatchEventModifier.HIGH);
            } catch (Exception e) {
                Grasscutter.getLogger()
                        .error(
                                "Unable to load the Gacha Manager Watch Service. If ServerOptions.watchGacha is true it will not auto-reload");
                e.printStackTrace();
            }
        } else {
            Grasscutter.getLogger().error("Cannot reinitialise watcher ");
        }
    }

    @Subscribe
    public synchronized void watchBannerJson(GameServerTickEvent tickEvent) {
        if (GAME_OPTIONS.watchGachaConfig) {
            try {
                WatchKey watchKey = watchService.take();

                for (WatchEvent<?> event : watchKey.pollEvents()) {
                    final Path changed = (Path) event.context();
                    if (changed.endsWith("Banners.json")) {
                        Grasscutter.getLogger()
                                .info("Change detected with banners.json. Reloading gacha config");
                        this.load();
                    }
                }

                boolean valid = watchKey.reset();
                if (!valid) {
                    Grasscutter.getLogger()
                            .error(
                                    "Unable to reset Gacha Manager Watch Key. Auto-reload of banners.json will no longer work.");
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    private synchronized GetGachaInfoRsp createProto(Player player) {
        GetGachaInfoRsp.Builder proto = GetGachaInfoRsp.newBuilder().setGachaRandom(12345);

        long currentTime = System.currentTimeMillis() / 1000L;

        Grasscutter.getLogger().debug("[Gacha] Building GetGachaInfoRsp — {} total banners configured, currentTime={}",
            getGachaBanners().size(), currentTime);

        // SB-06: what this player is being shown (see shownBanners).
        var shown = new Int2ObjectOpenHashMap<GachaBanner>();
        this.shownBanners.put(player.getUid(), shown);

        for (GachaBanner banner : getGachaBanners().values()) {
            if (isBannerAvailable(banner, currentTime)) {
                var info = banner.toProto(player);
                Grasscutter.getLogger().debug("[Gacha]   INCLUDED gachaType={} scheduleId={} prefabPath='{}' previewPrefab='{}' endTime={}",
                    info.getGachaType(), info.getScheduleId(),
                    info.getGachaPrefabPath(), info.getGachaPreviewPrefabPath(),
                    banner.getEndTime());
                proto.addGachaInfoList(info);
                shown.put(banner.getScheduleId(), banner);
            } else {
                Grasscutter.getLogger().debug("[Gacha]   SKIPPED gachaType={} scheduleId={} (beginTime={} endTime={} — outside window)",
                    banner.getGachaType(), banner.getScheduleId(),
                    banner.getBeginTime(), banner.getEndTime());
            }
        }

        int count = proto.getGachaInfoListCount();
        Grasscutter.getLogger().debug("[Gacha] Sending {} banner(s) to client.", count);
        if (count == 0) {
            Grasscutter.getLogger().warn("[Gacha] WARNING: zero banners in response — client will likely softlock.");
        }

        return proto.build();
    }

    private static boolean isBannerAvailable(GachaBanner banner, long now) {
        return banner.getBannerType() == BannerType.STANDARD
                || (banner.getBeginTime() <= now && now <= banner.getEndTime());
    }

    /**
     * SB-06: true if {@code current} is the banner the client was shown as {@code seen}: the same
     * object, or an identical reload of it (rotation re-creates the banner objects every swap, e.g.
     * the standard banner, which must not be refused just because the event banners rotated).
     */
    private static boolean isSameBanner(GachaBanner seen, GachaBanner current) {
        if (seen == current) return true;
        if (seen == null || current == null) return false;
        return seen.getGachaType() == current.getGachaType()
                && seen.getBannerType() == current.getBannerType()
                && Objects.equals(seen.getPrefabPath(), current.getPrefabPath())
                && Objects.equals(seen.getPreviewPrefabPath(), current.getPreviewPrefabPath())
                && Arrays.equals(seen.getRateUpItems5(), current.getRateUpItems5())
                && Arrays.equals(seen.getRateUpItems4(), current.getRateUpItems4());
    }

    public GetGachaInfoRsp toProto(Player player) {
        return createProto(player);
    }

    private class BannerPools {
        public int[] rateUpItems4;
        public int[] rateUpItems5;
        public int[] fallbackItems4Pool1;
        public int[] fallbackItems4Pool2;
        public int[] fallbackItems5Pool1;
        public int[] fallbackItems5Pool2;

        public BannerPools(GachaBanner banner) {
            rateUpItems4 = banner.getRateUpItems4();
            rateUpItems5 = banner.getRateUpItems5();
            fallbackItems4Pool1 = banner.getFallbackItems4Pool1();
            fallbackItems4Pool2 = banner.getFallbackItems4Pool2();
            fallbackItems5Pool1 = banner.getFallbackItems5Pool1();
            fallbackItems5Pool2 = banner.getFallbackItems5Pool2();

            if (banner.isAutoStripRateUpFromFallback()) {
                fallbackItems4Pool1 = Utils.setSubtract(fallbackItems4Pool1, rateUpItems4);
                fallbackItems4Pool2 = Utils.setSubtract(fallbackItems4Pool2, rateUpItems4);
                fallbackItems5Pool1 = Utils.setSubtract(fallbackItems5Pool1, rateUpItems5);
                fallbackItems5Pool2 = Utils.setSubtract(fallbackItems5Pool2, rateUpItems5);
            }
        }

        public void removeFromAllPools(int[] itemIds) {
            rateUpItems4 = Utils.setSubtract(rateUpItems4, itemIds);
            rateUpItems5 = Utils.setSubtract(rateUpItems5, itemIds);
            fallbackItems4Pool1 = Utils.setSubtract(fallbackItems4Pool1, itemIds);
            fallbackItems4Pool2 = Utils.setSubtract(fallbackItems4Pool2, itemIds);
            fallbackItems5Pool1 = Utils.setSubtract(fallbackItems5Pool1, itemIds);
            fallbackItems5Pool2 = Utils.setSubtract(fallbackItems5Pool2, itemIds);
        }
    }
}