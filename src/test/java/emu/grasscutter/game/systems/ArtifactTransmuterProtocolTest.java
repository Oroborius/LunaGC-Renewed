package emu.grasscutter.game.systems;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Decoding of Artifact Transmuter requests as sent by the 7.0 client. */
public final class ArtifactTransmuterProtocolTest {
    private static byte[] hex(String s) {
        return HexFormat.of().parseHex(s);
    }

    @Test
    public void definitionRequest() throws Exception {
        // Circlet (slot 5), CRIT Rate main, ATK% + CRIT DMG substats, offer row 46, cycle 3.
        var req = ArtifactTransmuterSystem.parseDefine(hex("2a0206164805582e68037014"));
        assertEquals(46, req.configId());
        assertEquals(3, req.scheduleId());
        assertEquals(5, req.slot());
        assertEquals(20, req.mainProp());
        assertEquals(List.of(6, 22), req.subProps());
    }

    @Test
    public void definitionRequestFlower() throws Exception {
        var req = ArtifactTransmuterSystem.parseDefine(hex("2a0214164801582e68037002"));
        assertEquals(1, req.slot());
        assertEquals(2, req.mainProp());
        assertEquals(List.of(20, 22), req.subProps());
    }

    @Test
    public void extractionRequest() throws Exception {
        // One artifact plus one artifact EXP material, cycle 3.
        var req = ArtifactTransmuterSystem.parseExtract(hex("2a078d818080a0e20948035a0608aab4061001"));
        assertEquals(3, req.scheduleId());
        assertEquals(1, req.guids().size());
        assertEquals(1, req.items().size());
        assertEquals(105002, req.items().get(0).getId());
        assertEquals(1, req.items().get(0).getCount());
    }

    @Test
    public void cycleRollsOverAndResetsLimits() {
        var state = new ArtifactTransmuterSystem.State();
        long start = java.time.Instant.parse("2026-08-12T04:00:00Z").getEpochSecond();
        state.ensureCycle(start + 1);
        assertEquals(1, state.scheduleId);
        state.extractedThisCycle = 1;
        state.definedSets.put(15048, 2);
        state.progress = 12.5;
        state.ensureCycle(start + 42L * 86400 + 1);
        assertEquals(2, state.scheduleId);
        assertEquals(0, state.extractedThisCycle);
        assertTrue(state.definedSets.isEmpty());
        assertEquals(12.5, state.progress);
        assertEquals(start + 2 * 42L * 86400, state.cycleEndTime);
    }
}
