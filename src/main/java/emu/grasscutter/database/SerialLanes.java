package emu.grasscutter.database;

import java.util.concurrent.*;
import java.util.function.BiConsumer;

/**
 * SB-07: a fixed set of single-thread "lanes". Every task submitted for the same key runs on the
 * same lane, so tasks for one key run one at a time and in submission order, while different keys
 * still run in parallel across lanes. Used for database saves: two saves of the same document used
 * to run concurrently on a shared pool, which made MongoDB reject one of two racing upserts of a
 * new document (E11000 duplicate key on _id) and could let an older snapshot overwrite a newer one.
 *
 * <p>Failures are reported to the error handler instead of disappearing into a discarded Future.
 * Has no dependency on the rest of the server so it can be unit-tested on its own.
 */
public final class SerialLanes {
    private final ExecutorService[] lanes;
    private final BiConsumer<Object, Throwable> errorHandler;

    /**
     * @param count Number of lanes (threads).
     * @param threadFactory Factory for the lane threads.
     * @param errorHandler Called with (key, error) when a task throws.
     */
    public SerialLanes(
            int count, ThreadFactory threadFactory, BiConsumer<Object, Throwable> errorHandler) {
        if (count < 1) throw new IllegalArgumentException("count must be >= 1");
        this.lanes = new ExecutorService[count];
        for (int i = 0; i < count; i++) {
            this.lanes[i] =
                    new ThreadPoolExecutor(
                            1,
                            1,
                            0L,
                            TimeUnit.MILLISECONDS,
                            new LinkedBlockingQueue<>(),
                            threadFactory,
                            new ThreadPoolExecutor.AbortPolicy());
        }
        this.errorHandler = errorHandler;
    }

    /**
     * The lane for a key. Keyed by object identity on purpose: a new document's Morphia id is
     * still null when its first save is queued and only set during that save, so keying by id
     * would send its first and second save to different lanes and let them race again.
     */
    private ExecutorService laneFor(Object key) {
        return this.lanes[Math.floorMod(System.identityHashCode(key), this.lanes.length)];
    }

    /**
     * Queues a task on the lane of {@code key}.
     *
     * @throws RejectedExecutionException if the lanes have been shut down.
     */
    public void submit(Object key, Runnable task) {
        this.laneFor(key)
                .execute(
                        () -> {
                            try {
                                task.run();
                            } catch (Throwable t) {
                                try {
                                    this.errorHandler.accept(key, t);
                                } catch (Throwable ignored) {
                                    // Never let the error handler kill the lane thread.
                                }
                            }
                        });
    }

    /** Stops accepting tasks and waits up to {@code timeout} for queued tasks to finish. */
    public boolean shutdownAndAwait(long timeout, TimeUnit unit) throws InterruptedException {
        for (var lane : this.lanes) lane.shutdown();
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        boolean all = true;
        for (var lane : this.lanes) {
            long left = deadline - System.nanoTime();
            if (left <= 0 || !lane.awaitTermination(left, TimeUnit.NANOSECONDS)) all = false;
        }
        return all;
    }

    /** Drops queued tasks and interrupts running ones. */
    public void shutdownNow() {
        for (var lane : this.lanes) lane.shutdownNow();
    }
}
