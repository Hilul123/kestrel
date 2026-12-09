package dev.kestrel.core;

import dev.kestrel.core.profile.TickReport;
import dev.kestrel.core.profile.TickReport.Category;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TickReportTest {
    @Test
    void reportsMillisecondsPerTickPerMod() {
        // 100 ticks over 5 s (20 TPS), 3000 ms inside ticks = 30 ms per tick.
        TickReport r = new TickReport(100, 3_000_000_000L, 5_000_000_000L)
                .add(Category.BLOCK_ENTITIES, "mekanism", 1_000_000_000L)  // 10 ms/tick
                .add(Category.EVENTS, "mekanism", 200_000_000L)            //  2 ms/tick
                .add(Category.ENTITIES, "minecraft", 500_000_000L);        //  5 ms/tick
        assertEquals(30.0, r.msPerTick(), 1e-9);
        assertEquals(20.0, r.tps(), 1e-9);
        var rows = r.rows();
        assertEquals("mekanism", rows.get(0).mod());
        assertEquals(12.0, rows.get(0).totalMsPerTick(), 1e-9);
        assertEquals(40.0, rows.get(0).percentOfTick(), 1e-9);
        assertEquals(13.0, r.otherMsPerTick(), 1e-9);
        var lines = r.lines(10);
        assertTrue(lines.get(0).contains("20.0 TPS"), lines.get(0));
        assertTrue(lines.get(1).contains("mekanism") && lines.get(1).contains("machines 10.00"), lines.get(1));
        assertTrue(lines.get(lines.size() - 1).contains("everything else"));
    }

    @Test
    void slowServerShowsLowTps() {
        // 50 ticks took 5 s of real time: 10 TPS.
        TickReport r = new TickReport(50, 4_000_000_000L, 5_000_000_000L);
        assertEquals(10.0, r.tps(), 1e-9);
        assertEquals(80.0, r.msPerTick(), 1e-9);
    }
}
