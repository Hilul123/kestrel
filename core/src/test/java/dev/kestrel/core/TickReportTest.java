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

    @Test
    void typeDetailsShowCostPerEntity() {
        TickReport r = new TickReport(100, 3_000_000_000L, 5_000_000_000L)
                .detail("entity minecraft:item", 100_000_000L, 20_000)    // 1 ms/tick, 200 per tick, 5 us each
                .detail("entity minecraft:zombie", 400_000_000L, 4_000)   // 4 ms/tick, 40 per tick, 100 us each
                .detail("entity minecraft:pig", 0, 10);                   // ignored
        var d = r.details();
        assertEquals(2, d.size());
        assertEquals("entity minecraft:zombie", d.get(0).type());
        assertEquals(4.0, d.get(0).msPerTick(), 1e-9);
        assertEquals(40.0, d.get(0).countPerTick(), 1e-9);
        assertEquals(100.0, d.get(0).microsEach(), 1e-9);
        assertEquals(5.0, d.get(1).microsEach(), 1e-9);
        var lines = r.detailLines(1);
        assertEquals(2, lines.size());
        assertTrue(lines.get(1).contains("minecraft:zombie") && lines.get(1).contains("count    40.0"), lines.get(1));
    }

    @Test
    void worldPartsAreSubtractedFromEverythingElse() {
        TickReport r = new TickReport(100, 3_000_000_000L, 5_000_000_000L)
                .add(Category.ENTITIES, "minecraft", 500_000_000L)   // 5 ms
                .world("chunk tasks", 1_000_000_000L)                 // 10 ms
                .note("120 new chunks");
        assertEquals(15.0, r.otherMsPerTick(), 1e-9);
        var lines = r.lines(0);
        assertTrue(lines.stream().anyMatch(l -> l.contains("chunk tasks") && l.contains("10.00 ms")), lines.toString());
        assertTrue(lines.get(lines.size() - 1).contains("120 new chunks"));
    }
}
