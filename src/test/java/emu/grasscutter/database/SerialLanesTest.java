package emu.grasscutter.database;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** SB-07: pure unit tests (no server, no database) for the per-object serial save lanes. */
public final class SerialLanesTest {
    private static SerialLanes lanes(List<Throwable> errors) {
        return new SerialLanes(
                6, r -> new Thread(r, "test-lane"), (key, err) -> errors.add(err));
    }

    @Test
    public void sameKeyRunsInOrderAndNeverConcurrently() throws Exception {
        var errors = Collections.synchronizedList(new ArrayList<Throwable>());
        var l = lanes(errors);
        var keys = new Object[20];
        for (int i = 0; i < keys.length; i++) keys[i] = new Object();
        var seen = new HashMap<Object, List<Integer>>();
        var running = new ConcurrentHashMap<Object, AtomicInteger>();
        var overlap = new AtomicInteger();
        for (var k : keys) {
            seen.put(k, Collections.synchronizedList(new ArrayList<>()));
            running.put(k, new AtomicInteger());
        }
        for (int n = 0; n < 200; n++) {
            for (var k : keys) {
                final int seq = n;
                l.submit(
                        k,
                        () -> {
                            if (running.get(k).incrementAndGet() > 1) overlap.incrementAndGet();
                            Thread.onSpinWait();
                            seen.get(k).add(seq);
                            running.get(k).decrementAndGet();
                        });
            }
        }
        assertTrue(l.shutdownAndAwait(30, TimeUnit.SECONDS));
        assertEquals(0, overlap.get(), "two tasks for the same key ran at the same time");
        for (var k : keys) {
            var list = seen.get(k);
            assertEquals(200, list.size());
            for (int i = 0; i < 200; i++) assertEquals(i, list.get(i), "out of order");
        }
        assertTrue(errors.isEmpty());
    }

    @Test
    public void failuresAreReportedAndLaneKeepsWorking() throws Exception {
        var errors = Collections.synchronizedList(new ArrayList<Throwable>());
        var l = lanes(errors);
        var key = new Object();
        var after = new AtomicInteger();
        l.submit(key, () -> { throw new IllegalStateException("boom"); });
        l.submit(key, after::incrementAndGet);
        assertTrue(l.shutdownAndAwait(10, TimeUnit.SECONDS));
        assertEquals(1, errors.size());
        assertEquals("boom", errors.get(0).getMessage());
        assertEquals(1, after.get());
    }

    @Test
    public void rejectsAfterShutdown() throws Exception {
        var l = lanes(new ArrayList<>());
        assertTrue(l.shutdownAndAwait(5, TimeUnit.SECONDS));
        assertThrows(RejectedExecutionException.class, () -> l.submit(new Object(), () -> {}));
    }
}
