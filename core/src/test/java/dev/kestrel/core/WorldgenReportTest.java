package dev.kestrel.core;

import dev.kestrel.core.profile.WorldgenReport;
import dev.kestrel.core.profile.WorldgenReport.Kind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WorldgenReportTest {
    @Test
    void groupsByModAndShowsTimePerChunk() {
        WorldgenReport r = new WorldgenReport(100)
                .add(Kind.STEP, "features", 900_000_000L, 100)
                .add(Kind.FEATURE, "biomeswevegone:big_tree", 400_000_000L, 2000)   // 4 ms per chunk
                .add(Kind.FEATURE, "biomeswevegone:big_tree", 100_000_000L, 500)
                .add(Kind.STRUCTURE_LAYOUT, "minecraft:village_plains", 200_000_000L, 3)
                .add(Kind.FEATURE, "minecraft:ore_iron", 100_000_000L, 10_000);
        var mods = r.mods();
        assertEquals("biomeswevegone", mods.get(0).getKey());
        assertEquals(500_000_000L, mods.get(0).getValue());
        assertEquals(300_000_000L, mods.get(1).getValue());
        var lines = r.lines(10);
        assertTrue(lines.get(0).contains("100 new chunks"));
        assertTrue(lines.stream().anyMatch(l -> l.contains("features") && l.contains("9.00 ms")), lines.toString());
        assertTrue(lines.stream().anyMatch(l -> l.contains("biomeswevegone:big_tree") && l.contains("5.00 ms") && l.contains("200.0 us each")), lines.toString());
    }

    @Test
    void emptyWhenNothingGenerated() {
        assertTrue(new WorldgenReport(0).lines(10).isEmpty());
    }
}
