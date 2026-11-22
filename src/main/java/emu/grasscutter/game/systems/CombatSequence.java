package emu.grasscutter.game.systems;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Server-side sequence counter for forwarded combat invocations.
 *
 * <p>Observed in co-op testing: when the server forwards a CombatInvocationsNotify with
 * client_sequence_id left at 0, remote peer avatars appear but never animate (they stay frozen);
 * handing out a strictly increasing client_sequence_id on each forwarded notify makes them animate.
 * On the server -&gt; client (forward) direction the server owns that counter, so it is issued here.
 */
public final class CombatSequence {
    private CombatSequence() {}

    private static final AtomicInteger SEQ = new AtomicInteger(1);

    public static int next() {
        return SEQ.incrementAndGet();
    }
}
