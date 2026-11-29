package emu.grasscutter.database;

import static com.mongodb.client.model.Filters.eq;

import dev.morphia.query.*;
import dev.morphia.query.experimental.filters.Filters;
import emu.grasscutter.*;
import emu.grasscutter.game.Account;
import emu.grasscutter.game.achievement.Achievements;
import emu.grasscutter.game.activity.PlayerActivityData;
import emu.grasscutter.game.activity.musicgame.MusicGameBeatmap;
import emu.grasscutter.game.avatar.Avatar;
import emu.grasscutter.game.battlepass.BattlePassManager;
import emu.grasscutter.game.dailytask.DailyTaskManager;
import emu.grasscutter.game.friends.Friendship;
import emu.grasscutter.game.gacha.GachaRecord;
import emu.grasscutter.game.home.GameHome;
import emu.grasscutter.game.inventory.GameItem;
import emu.grasscutter.game.mail.Mail;
import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.player.Player;
import emu.grasscutter.game.quest.GameMainQuest;
import emu.grasscutter.game.world.SceneGroupInstance;
import emu.grasscutter.utils.objects.Returnable;
import io.netty.util.concurrent.FastThreadLocalThread;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import lombok.Getter;

public final class DatabaseHelper {
    @Getter
    private static final ExecutorService eventExecutor =
            new ThreadPoolExecutor(
                    6,
                    6,
                    60,
                    TimeUnit.SECONDS,
                    new LinkedBlockingDeque<>(),
                    FastThreadLocalThread::new,
                    new ThreadPoolExecutor.AbortPolicy());

    // SB-07: saves go through per-object serial lanes instead of the shared 6-thread pool, so two
    // saves of the same object can no longer run at the same time (that raced the upserts of new
    // documents into E11000 duplicate-key errors, ~90 in mongod.log, and could write an older
    // snapshot over a newer one). Different objects still save in parallel on 6 lanes. Failures
    // are logged; before, they disappeared with the discarded Future.
    private static final AtomicInteger saveThreadCounter = new AtomicInteger();
    private static final SerialLanes saveLanes =
            new SerialLanes(
                    6,
                    r -> new FastThreadLocalThread(r, "DatabaseSave-" + saveThreadCounter.incrementAndGet()),
                    DatabaseHelper::logSaveError);

    /**
     * Saves an object on the account datastore.
     *
     * @param object The object to save.
     */
    public static void saveAccountAsync(Object object) {
        DatabaseHelper.queueSave(object, () -> DatabaseManager.getAccountDatastore().save(object));
    }

    /**
     * Saves an object on the game datastore.
     *
     * @param object The object to save.
     */
    public static void saveGameAsync(Object object) {
        DatabaseHelper.queueSave(object, () -> DatabaseManager.getGameDatastore().save(object));
    }

    /**
     * Saves the player and waits until it is written, together with any save of it still queued.
     * Used on logout: the next login reads the player back from the database, and must not start
     * from an older copy. If the lane does not finish in time (stuck), the player is written directly.
     */
    public static void savePlayerNow(Player player) {
        var done = new CompletableFuture<Void>();
        Runnable save = retryOnConcurrentChange(() -> DatabaseManager.getGameDatastore().save(player));
        try {
            saveLanes.submit(
                    player,
                    () -> {
                        try {
                            save.run();
                            done.complete(null);
                        } catch (Throwable t) {
                            done.completeExceptionally(t);
                        }
                    });
            done.get(5, TimeUnit.SECONDS);
            return;
        } catch (TimeoutException stuck) {
            Grasscutter.getLogger()
                    .warn("[Database] Save of player {} did not finish in 5s; writing it directly.", player.getUid());
        } catch (Exception e) {
            logSaveError(player, e instanceof ExecutionException ? e.getCause() : e);
        }
        try {
            save.run();
        } catch (Throwable t) {
            logSaveError(player, t);
        }
    }

    /** SB-07: queue a save on the object's lane; if the lanes are shut down, save right here. */
    private static void queueSave(Object object, Runnable save) {
        save = retryOnConcurrentChange(save);
        try {
            saveLanes.submit(object, save);
        } catch (RejectedExecutionException shuttingDown) {
            // Late save during shutdown: do it synchronously rather than lose it.
            try {
                save.run();
            } catch (Throwable t) {
                logSaveError(object, t);
            }
        }
    }

    /**
     * SB-31: saves run on the save lanes while the game thread keeps changing the same object, so
     * encoding a list that is being modified throws ConcurrentModificationException and that save
     * was lost (seen at login and when opening the wish screen). Retry a few times - the change
     * that collided is over within milliseconds - before giving up and logging.
     */
    private static Runnable retryOnConcurrentChange(Runnable save) {
        return () -> {
            for (int attempt = 1; ; attempt++) {
                try {
                    save.run();
                    return;
                } catch (java.util.ConcurrentModificationException e) {
                    if (attempt >= 5) throw e;
                    try {
                        Thread.sleep(25L * attempt);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }
            }
        };
    }

    private static void logSaveError(Object object, Throwable error) {
        Object id = null;
        try {
            id = DatabaseManager.getGameDatastore().getMapper().getId(object);
        } catch (Throwable ignored) {
        }
        Grasscutter.getLogger()
                .error(
                        "[Database] Failed to write (save/delete) {} (id {}).",
                        object != null ? object.getClass().getSimpleName() : "null",
                        id,
                        error);
    }

    /**
     * SB-07: waits for queued saves to be written (server shutdown). Call after everything that
     * may still queue saves has stopped; later saves are then written synchronously.
     */
    public static void shutdownSaves(long timeout, TimeUnit unit) throws InterruptedException {
        if (!saveLanes.shutdownAndAwait(timeout, unit)) {
            Grasscutter.getLogger().warn("[Database] Not all queued saves finished before shutdown.");
            saveLanes.shutdownNow();
        }
    }

    /**
     * Runs a runnable on the event executor. Should be limited to database-related operations.
     *
     * @param runnable The runnable to run.
     */
    public static void asyncOperation(Runnable runnable) {
        // SB-07: log failures instead of losing them in the discarded Future.
        DatabaseHelper.eventExecutor.submit(
                () -> {
                    try {
                        runnable.run();
                    } catch (Throwable t) {
                        Grasscutter.getLogger().error("[Database] Async database operation failed.", t);
                    }
                });
    }

    /**
     * Fetches an object asynchronously.
     *
     * @param task The task to run.
     * @return The future.
     */
    public static <T> CompletableFuture<T> fetchAsync(Returnable<T> task) {
        var future = new CompletableFuture<T>();

        // Run the task on the event executor.
        DatabaseHelper.eventExecutor.submit(
                () -> {
                    try {
                        future.complete(task.invoke());
                    } catch (Exception e) {
                        future.completeExceptionally(e);
                    }
                });

        return future;
    }

    public static Account createAccount(String username) {
        return createAccountWithUid(username, 0);
    }

    public static Account createAccountWithUid(String username, int reservedUid) {
        // Unique names only
        if (DatabaseHelper.checkIfAccountExists(username)) {
            return null;
        }

        // Make sure there are no id collisions
        if (reservedUid > 0) {
            // Cannot make account with the same uid as the server console
            if (reservedUid == GameConstants.SERVER_CONSOLE_UID) {
                return null;
            }

            if (DatabaseHelper.checkIfAccountExists(reservedUid)) {
                return null;
            }

            // Make sure no existing player already has this id.
            if (DatabaseHelper.checkIfPlayerExists(reservedUid)) {
                return null;
            }
        }

        // Account
        @SuppressWarnings("deprecation")
        Account account = new Account();
        account.setUsername(username);
        account.setId(Integer.toString(DatabaseManager.getNextId(account)));

        if (reservedUid > 0) {
            account.setReservedPlayerUid(reservedUid);
        }

        DatabaseHelper.saveAccount(account);
        return account;
    }

    @Deprecated
    public static Account createAccountWithPassword(String username, String password) {
        // Unique names only
        Account exists = DatabaseHelper.getAccountByName(username);
        if (exists != null) {
            return null;
        }

        // Account
        Account account = new Account();
        account.setId(Integer.toString(DatabaseManager.getNextId(account)));
        account.setUsername(username);
        account.setPassword(password);
        DatabaseHelper.saveAccount(account);
        return account;
    }

    public static void saveAccount(Account account) {
        DatabaseHelper.saveAccountAsync(account);
    }

    public static Account getAccountByName(String username) {
        return DatabaseManager.getAccountDatastore()
                .find(Account.class)
                .filter(Filters.eq("username", username))
                .first();
    }

    public static Account getAccountByToken(String token) {
        if (token == null) return null;
        return DatabaseManager.getAccountDatastore()
                .find(Account.class)
                .filter(Filters.eq("token", token))
                .first();
    }

    public static Account getAccountBySessionKey(String sessionKey) {
        if (sessionKey == null) return null;
        return DatabaseManager.getAccountDatastore()
                .find(Account.class)
                .filter(Filters.eq("sessionKey", sessionKey))
                .first();
    }

    public static Account getAccountById(String uid) {
        return DatabaseManager.getAccountDatastore()
                .find(Account.class)
                .filter(Filters.eq("_id", uid))
                .first();
    }

    public static Account getAccountByPlayerId(int playerId) {
        return DatabaseManager.getAccountDatastore()
                .find(Account.class)
                .filter(Filters.eq("reservedPlayerId", playerId))
                .first();
    }

    public static boolean checkIfAccountExists(String name) {
        return DatabaseManager.getAccountDatastore()
                        .find(Account.class)
                        .filter(Filters.eq("username", name))
                        .count()
                > 0;
    }

    public static boolean checkIfAccountExists(int reservedUid) {
        return DatabaseManager.getAccountDatastore()
                        .find(Account.class)
                        .filter(Filters.eq("reservedPlayerId", reservedUid))
                        .count()
                > 0;
    }

    public static synchronized void deleteAccount(Account target) {
        // To delete an account, we need to also delete all the other documents in the database that
        // reference the account.
        // This should optimally be wrapped inside a transaction, to make sure an error thrown mid-way
        // does not leave the
        // database in an inconsistent state, but unfortunately Mongo only supports that when we have a
        // replica set ...

        Player player = Grasscutter.getGameServer().getPlayerByAccountId(target.getId());

        // Close session first
        if (player != null) {
            player.getSession().close();
        } else {
            player = getPlayerByAccount(target);
            if (player == null) return;
        }
        int uid = player.getUid();

        DatabaseHelper.asyncOperation(
                () -> {
                    // Delete data from collections
                    DatabaseManager.getGameDatabase().getCollection("achievements").deleteMany(eq("uid", uid));
					DatabaseManager.getGameDatabase().getCollection("dailytasks").deleteMany(eq("ownerUid", uid));
                    DatabaseManager.getGameDatabase().getCollection("activities").deleteMany(eq("uid", uid));
                    DatabaseManager.getGameDatabase().getCollection("homes").deleteMany(eq("ownerUid", uid));
                    DatabaseManager.getGameDatabase().getCollection("mail").deleteMany(eq("ownerUid", uid));
                    DatabaseManager.getGameDatabase().getCollection("avatars").deleteMany(eq("ownerId", uid));
                    DatabaseManager.getGameDatabase().getCollection("gachas").deleteMany(eq("ownerId", uid));
                    DatabaseManager.getGameDatabase().getCollection("items").deleteMany(eq("ownerId", uid));
                    DatabaseManager.getGameDatabase().getCollection("quests").deleteMany(eq("ownerUid", uid));
                    DatabaseManager.getGameDatabase().getCollection("battlepass").deleteMany(eq("ownerUid", uid));

                    // Delete friendships.
                    // Here, we need to make sure to not only delete the deleted account's friendships,
                    // but also all friendship entries for that account's friends.
                    DatabaseManager.getGameDatabase()
                            .getCollection("friendships")
                            .deleteMany(eq("ownerId", uid));
                    DatabaseManager.getGameDatabase()
                            .getCollection("friendships")
                            .deleteMany(eq("friendId", uid));

                    // Delete the player last.
                    DatabaseManager.getGameDatastore()
                            .find(Player.class)
                            .filter(Filters.eq("id", uid))
                            .delete();

                    // Finally, delete the account itself.
                    DatabaseManager.getAccountDatastore()
                            .find(Account.class)
                            .filter(Filters.eq("id", target.getId()))
                            .delete();
                });
    }

    public static <T> Stream<T> getByGameClass(Class<T> classType) {
        return DatabaseManager.getGameDatastore().find(classType).stream();
    }

    @Deprecated(forRemoval = true)
    public static List<Player> getAllPlayers() {
        return DatabaseManager.getGameDatastore().find(Player.class).stream().toList();
    }

    public static Player getPlayerByUid(int id) {
        return DatabaseManager.getGameDatastore()
                .find(Player.class)
                .filter(Filters.eq("_id", id))
                .first();
    }

    @Deprecated
    public static Player getPlayerByAccount(Account account) {
        return DatabaseManager.getGameDatastore()
                .find(Player.class)
                .filter(Filters.eq("accountId", account.getId()))
                .first();
    }

    public static Player getPlayerByAccount(Account account, Class<? extends Player> playerClass) {
        return DatabaseManager.getGameDatastore()
                .find(playerClass)
                .filter(Filters.eq("accountId", account.getId()))
                .first();
    }

    /**
     * Use {@link DatabaseHelper#getPlayerByAccount(Account, Class)} for creating a real player. This
     * method is used for fetching the player's data.
     *
     * @param accountId The account's ID.
     * @return The player.
     */
    public static Player getPlayerByAccount(String accountId) {
        return DatabaseManager.getGameDatastore()
                .find(Player.class)
                .filter(Filters.eq("accountId", accountId))
                .first();
    }

    public static boolean checkIfPlayerExists(int uid) {
        return DatabaseManager.getGameDatastore()
                        .find(Player.class)
                        .filter(Filters.eq("_id", uid))
                        .count()
                > 0;
    }

    public static synchronized void generatePlayerUid(Player character, int reservedId) {
        // Check if reserved id
        int id;
        if (reservedId > 0 && !checkIfPlayerExists(reservedId)) {
            id = reservedId;
            character.setUid(id);
        } else {
            do {
                id = DatabaseManager.getNextId(character);
            } while (checkIfPlayerExists(id));
            character.setUid(id);
        }

        // Save to database
        DatabaseHelper.saveGameAsync(character);
    }

    public static synchronized int getNextPlayerId(int reservedId) {
        // Check if reserved id
        int id;
        if (reservedId > 0 && !checkIfPlayerExists(reservedId)) {
            id = reservedId;
        } else {
            do {
                id = DatabaseManager.getNextId(Player.class);
            } while (checkIfPlayerExists(id));
        }
        return id;
    }

    public static void savePlayer(Player character) {
        DatabaseHelper.saveGameAsync(character);
    }

    public static void saveAvatar(Avatar avatar) {
        DatabaseHelper.saveGameAsync(avatar);
    }

    /**
     * Fetches all avatars of a player.
     *
     * @param player The player.
     * @return The list of avatars.
     */
    public static List<Avatar> getAvatars(Player player) {
        return DatabaseManager.getGameDatastore()
                .find(Avatar.class)
                .filter(Filters.eq("ownerId", player.getUid()))
                .stream()
                .toList();
    }

    public static void saveItem(GameItem item) {
        DatabaseHelper.saveGameAsync(item);
    }

    public static void deleteItem(GameItem item) {
        // SB-07: same lane as its saves, so a queued save cannot re-create it after the delete.
        DatabaseHelper.queueSave(item, () -> DatabaseManager.getGameDatastore().delete(item));
    }

    /**
     * Fetches all items of a player.
     *
     * @param player The player.
     * @return The list of items.
     */
    public static List<GameItem> getInventoryItems(Player player) {
        return DatabaseManager.getGameDatastore()
                .find(GameItem.class)
                .filter(Filters.eq("ownerId", player.getUid()))
                .stream()
                .toList();
    }

    public static List<Friendship> getFriends(Player player) {
        return DatabaseManager.getGameDatastore()
                .find(Friendship.class)
                .filter(Filters.eq("ownerId", player.getUid()))
                .stream()
                .toList();
    }

    public static List<Friendship> getReverseFriends(Player player) {
        return DatabaseManager.getGameDatastore()
                .find(Friendship.class)
                .filter(Filters.eq("friendId", player.getUid()))
                .stream()
                .toList();
    }

    public static void saveFriendship(Friendship friendship) {
        DatabaseHelper.saveGameAsync(friendship);
    }

    public static void deleteFriendship(Friendship friendship) {
        // SB-07: same lane as its saves, so a queued save cannot re-create it after the delete.
        DatabaseHelper.queueSave(friendship, () -> DatabaseManager.getGameDatastore().delete(friendship));
    }

    public static Friendship getReverseFriendship(Friendship friendship) {
        return DatabaseManager.getGameDatastore()
                .find(Friendship.class)
                .filter(
                        Filters.and(
                                Filters.eq("ownerId", friendship.getFriendId()),
                                Filters.eq("friendId", friendship.getOwnerId())))
                .first();
    }

    public static List<GachaRecord> getGachaRecords(int ownerId, int page, int gachaType) {
        return getGachaRecords(ownerId, page, gachaType, 10);
    }

    public static List<GachaRecord> getGachaRecords(
            int ownerId, int page, int gachaType, int pageSize) {
        return DatabaseManager.getGameDatastore()
                .find(GachaRecord.class)
                .filter(Filters.eq("ownerId", ownerId), Filters.eq("gachaType", gachaType))
                .iterator(
                        new FindOptions()
                                .sort(Sort.descending("transactionDate"), Sort.descending("_id"))
                                .skip(pageSize * page)
                                .limit(pageSize))
                .toList();
    }

    public static long getGachaRecordsMaxPage(int ownerId, int page, int gachaType) {
        return getGachaRecordsMaxPage(ownerId, page, gachaType, 10);
    }

    public static long getGachaRecordsMaxPage(int ownerId, int page, int gachaType, int pageSize) {
        long count =
                DatabaseManager.getGameDatastore()
                        .find(GachaRecord.class)
                        .filter(Filters.eq("ownerId", ownerId), Filters.eq("gachaType", gachaType))
                        .count();
        return count / pageSize + (count % pageSize > 0 ? 1 : 0);
    }

    public static void saveGachaRecord(GachaRecord gachaRecord) {
        DatabaseHelper.saveGameAsync(gachaRecord);
    }

    public static List<Mail> getAllMail(Player player) {
        return DatabaseManager.getGameDatastore()
                .find(Mail.class)
                .filter(Filters.eq("ownerUid", player.getUid()))
                .stream()
                .toList();
    }

    public static void saveMail(Mail mail) {
        DatabaseHelper.saveGameAsync(mail);
    }

    public static void deleteMail(Mail mail) {
        // SB-07: same lane as its saves, so a queued save cannot re-create it after the delete.
        DatabaseHelper.queueSave(mail, () -> DatabaseManager.getGameDatastore().delete(mail));
    }

    public static List<GameMainQuest> getAllQuests(Player player) {
        return DatabaseManager.getGameDatastore()
                .find(GameMainQuest.class)
                .filter(Filters.eq("ownerUid", player.getUid()))
                .stream()
                .toList();
    }

    public static void saveQuest(GameMainQuest quest) {
        DatabaseHelper.saveGameAsync(quest);
    }

    public static void deleteQuest(GameMainQuest quest) {
        // SB-07: same lane as its saves, so a queued save cannot re-create it after the delete.
        DatabaseHelper.queueSave(quest, () -> DatabaseManager.getGameDatastore().delete(quest));
    }

    public static GameHome getHomeByUid(int id) {
        return DatabaseManager.getGameDatastore()
                .find(GameHome.class)
                .filter(Filters.eq("ownerUid", id))
                .first();
    }

    public static void saveHome(GameHome gameHome) {
        DatabaseHelper.saveGameAsync(gameHome);
    }

    public static BattlePassManager loadBattlePass(Player player) {
        BattlePassManager manager =
                DatabaseManager.getGameDatastore()
                        .find(BattlePassManager.class)
                        .filter(Filters.eq("ownerUid", player.getUid()))
                        .first();
        if (manager == null) {
            manager = new BattlePassManager(player);
            manager.save();
        } else {
            manager.setPlayer(player);
        }
        return manager;
    }

    public static void saveBattlePass(BattlePassManager manager) {
        DatabaseHelper.saveGameAsync(manager);
    }

	public static DailyTaskManager loadDailyTaskManager(Player player) {
		DailyTaskManager manager =
				DatabaseManager.getGameDatastore()
						.find(DailyTaskManager.class)
						.filter(Filters.eq("ownerUid", player.getUid()))
						.first();

		if (manager == null) {
			manager = new DailyTaskManager(player);
			manager.save();
		} else {
			manager.setPlayer(player);
		}

		return manager;
	}

	public static void saveDailyTaskManager(DailyTaskManager manager) {
		try {
			/*
			 * Daily commission state is intentionally saved synchronously.
			 *
			 * The manager contains the daily quota date, selected tasks,
			 * progress and completion-reward state. These writes are rare and
			 * must be durable before the caller continues or the server exits.
			 */
			DatabaseManager.getGameDatastore().save(manager);
		} catch (Exception e) {
			Grasscutter.getLogger().error("[DailyTask] Failed to persist daily commission state " + "for UID {}.", manager.getOwnerUid(), e);
		}
	}

    public static PlayerActivityData getPlayerActivityData(int uid, int activityId) {
        return DatabaseManager.getGameDatastore()
                .find(PlayerActivityData.class)
                .filter(Filters.and(Filters.eq("uid", uid), Filters.eq("activityId", activityId)))
                .first();
    }

    public static void savePlayerActivityData(PlayerActivityData playerActivityData) {
        DatabaseHelper.saveGameAsync(playerActivityData);
    }

    public static MusicGameBeatmap getMusicGameBeatmap(long musicShareId) {
        return DatabaseManager.getGameDatastore()
                .find(MusicGameBeatmap.class)
                .filter(Filters.eq("musicShareId", musicShareId))
                .first();
    }

    public static void saveMusicGameBeatmap(MusicGameBeatmap musicGameBeatmap) {
        DatabaseHelper.saveGameAsync(musicGameBeatmap);
    }

    @Nullable public static Achievements getAchievementData(int uid) {
        try {
            return DatabaseManager.getGameDatastore()
                    .find(Achievements.class)
                    .filter(Filters.and(Filters.eq("uid", uid)))
                    .first();
        } catch (IllegalArgumentException e) {
            Grasscutter.getLogger()
                    .debug("Error occurred while getting uid " + uid + "'s achievement data", e);
            DatabaseManager.getGameDatabase().getCollection("achievements").deleteMany(eq("uid", uid));
            return null;
        }
    }

    public static void saveAchievementData(Achievements achievements) {
        DatabaseHelper.saveGameAsync(achievements);
    }

    public static void saveGroupInstance(SceneGroupInstance instance) {
        DatabaseHelper.saveGameAsync(instance);
    }

    public static SceneGroupInstance loadGroupInstance(int groupId, Player owner) {
        return DatabaseManager.getGameDatastore()
                .find(SceneGroupInstance.class)
                .filter(Filters.and(Filters.eq("ownerUid", owner.getUid()), Filters.eq("groupId", groupId)))
                .first();
    }
}
