package emu.grasscutter.game.dungeons.challenge;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.game.entity.EntityGadget;
import emu.grasscutter.game.entity.EntityMonster;
import emu.grasscutter.scripts.data.SceneTrigger;
import emu.grasscutter.server.packet.send.PacketChallengeDataNotify;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.Getter;

/**
 * Overworld "father / child" challenge orchestration, driven by the ScriptLib calls
 * CreateFatherChallenge / AttachChildChallenge / StartFatherChallenge / StopChallenge.
 *
 * <p>A father is a timer whose goal is a number of completed <em>child</em> challenges; each child is
 * an ordinary {@link WorldChallenge} built by {@link
 * emu.grasscutter.game.dungeons.challenge.factory.ChallengeFactory} (kill-count etc.) and drives
 * itself to {@code done()} through its own triggers. The father is polled from the scene tick and
 * finishes when enough children have succeeded, or fails on timeout.
 *
 * <p>This lives ALONGSIDE the scene's single legacy {@code challenge} (domains / Spiral Abyss /
 * tower) and never touches it: it is stored in its own per-(group,index) map and only ever acts on
 * the WorldChallenge objects it created.
 */
@Getter
public class FatherChallenge {
    private final WorldChallenge father;
    private final Map<Integer, WorldChallenge> children = new ConcurrentHashMap<>();
    private final int successGoal;
    private final int groupId;
    private volatile boolean started = false;
    private final AtomicBoolean finished = new AtomicBoolean(false);
    private int lastReportedScore = -1;

    public FatherChallenge(WorldChallenge father, int successGoal, int groupId) {
        this.father = father;
        this.successGoal = successGoal;
        this.groupId = groupId;
    }

    /** Attach a child; if the father is already running, start the child immediately (scripts can
     *  attach children dynamically after StartFatherChallenge). */
    public void attachChild(int childIndex, WorldChallenge child) {
        this.children.put(childIndex, child);
        if (this.started && !this.finished.get()) {
            safe(child::start);
        }
    }

    public void start() {
        if (this.started) return;
        this.started = true;
        safe(this.father::start);
        this.children.values().forEach(c -> safe(c::start));
    }

    public void onMonsterDeath(EntityMonster monster) {
        this.children.values().forEach(c -> safe(() -> c.onMonsterDeath(monster)));
    }

    public void onGadgetDeath(EntityGadget gadget) {
        this.children.values().forEach(c -> safe(() -> c.onGadgetDeath(gadget)));
    }

    public void onGroupTriggerDeath(SceneTrigger trigger) {
        this.children.values().forEach(c -> safe(() -> c.onGroupTriggerDeath(trigger)));
    }

    /** Polled from the scene tick: complete the father when enough children have succeeded, or fail
     *  it on timeout. */
    public void tick() {
        if (!this.started || this.finished.get() || !this.father.inProgress()) return;
        this.children.values().forEach(c -> safe(c::onCheckTimeOut));

        long succeeded = this.children.values().stream().filter(WorldChallenge::isSuccess).count();
        this.father.getScore().set((int) succeeded);
        if (succeeded != this.lastReportedScore) {
            this.lastReportedScore = (int) succeeded;
            safe(
                    () ->
                            this.father
                                    .getScene()
                                    .broadcastPacket(
                                            new PacketChallengeDataNotify(this.father, 1, (int) succeeded)));
        }

        if (this.successGoal > 0 && succeeded >= this.successGoal) {
            finish(true);
            return;
        }
        int limit = this.father.getTimeLimit();
        if (limit > 0
                && (this.father.getScene().getSceneTimeSeconds() - this.father.getStartedAt()) >= limit) {
            finish(false);
        }
    }

    /** success=true: father goal reached (completed children already cleaned up their own groups, so
     *  leave them). success=false: timeout / explicit stop with fail — fail any still-running
     *  children so their monsters are cleared. */
    public void finish(boolean success) {
        if (!this.finished.compareAndSet(false, true)) return;
        if (!success) {
            this.children.values().stream()
                    .filter(WorldChallenge::inProgress)
                    .forEach(c -> safe(c::fail));
        }
        safe(
                () -> {
                    if (success) this.father.done();
                    else this.father.fail();
                });
    }

    public boolean isFinished() {
        return this.finished.get();
    }

    private static void safe(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            Grasscutter.getLogger().warn("[FatherChallenge] step failed", t);
        }
    }
}
