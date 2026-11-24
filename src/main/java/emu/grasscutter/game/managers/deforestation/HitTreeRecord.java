package emu.grasscutter.game.managers.deforestation;

public class HitTreeRecord {
    private final int unique;
    private short count; // hit this tree times
    private long time; // last available hitting time

    HitTreeRecord(int unique) {
        this.count = 0;
        this.time = 0;
        this.unique = unique;
    }

    private boolean expired(long now) {
        return now - time >= DeforestationManager.RECORD_EXPIRED_SECONDS * 1000L;
    }

    boolean canHarvest(long now) {
        return count < DeforestationManager.RECORD_MAX_TIMES || expired(now);
    }

    void harvest(long now) {
        if (expired(now)) {
            count = 0;
        }
        count++;
        time = now;
    }

    /** get unique id */
    public int getUnique() {
        return unique;
    }

    @Override
    public String toString() {
        return "HitTreeRecord{" + "unique=" + unique + ", count=" + count + ", time=" + time + '}';
    }
}
