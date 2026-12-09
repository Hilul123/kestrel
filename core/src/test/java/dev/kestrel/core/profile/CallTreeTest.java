package dev.kestrel.core.profile;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CallTreeTest {
    private static CallTree sample() {
        CallTree t = new CallTree("client thread");
        t.enterAt(0, "ClientTickEvent.Post", "ars_nouveau", "ClientEvents.tick");
        t.enterAt(10, "RenderLevelStageEvent", "create", "Outliner.render"); // fired from inside ars
        t.exitAt(40);
        t.exitAt(100);
        t.enterAt(200, "ClientTickEvent.Post", "ars_nouveau", "ClientEvents.tick");
        t.exitAt(250);
        t.enterAt(300, "ClientTickEvent.Post", "journeymap", "Minimap.tick");
        t.exitAt(320);
        return t;
    }

    @Test
    void nestedTimeIsSubtractedFromOwnTime() {
        CallTree t = sample();
        assertEquals(170, t.root().totalNanos());
        assertEquals(3, t.root().calls()); // top-level calls only
        var ars = FlameExport.listeners(t).stream().filter(l -> l.mod().equals("ars_nouveau")).findFirst().orElseThrow();
        assertEquals(150 - 30, ars.selfNanos());
        assertEquals(150, ars.totalNanos());
        assertEquals(2, ars.calls());
        var create = FlameExport.listeners(t).stream().filter(l -> l.mod().equals("create")).findFirst().orElseThrow();
        assertEquals(30, create.selfNanos());
        assertEquals("RenderLevelStageEvent", create.event());
    }

    @Test
    void modsSortedByOwnTime() {
        var mods = FlameExport.modsBySelf(sample());
        assertEquals("ars_nouveau", mods.get(0).getKey());
        assertEquals(120L, mods.get(0).getValue());
        assertEquals(List.of("ars_nouveau", "create", "journeymap"), mods.stream().map(e -> e.getKey()).toList());
    }

    @Test
    void foldedStacksUseOwnTimeAndNoSpacesInFrames() {
        CallTree t = new CallTree("client thread");
        t.enterAt(0, "Ev", "mod", "a b;c");
        t.exitAt(5_000);
        List<String> f = FlameExport.folded(t);
        assertTrue(f.contains("client_thread;Ev;mod;a_b,c 5"), f.toString());
    }

    @Test
    void exitWithoutEnterAndDeepNestingAreSafe() {
        CallTree t = new CallTree("x");
        t.exitAt(5);
        for (int i = 0; i < 200; i++) t.enterAt(i, "e", "m", "l");
        for (int i = 0; i < 200; i++) t.exitAt(1000);
        assertTrue(t.root().totalNanos() > 0);
    }

    @Test
    void htmlEmbedsDataSafely() {
        CallTree t = new CallTree("client thread");
        t.enterAt(0, "Ev", "mod", "</script><b>\"x\"");
        t.exitAt(5_000_000);
        String html = FlameExport.html("Title", "sub", t, 1);
        assertFalse(html.contains("</script><b>"));
        assertTrue(html.contains("const TREE={\"n\":\"client thread\""));
        assertTrue(html.startsWith("<!DOCTYPE html>"));
    }

    @Test
    void summaryListsTopListener() {
        List<String> s = FlameExport.summary("Kestrel listeners", sample(), 1e-6, 10);
        assertTrue(s.stream().anyMatch(l -> l.contains("ars_nouveau | ClientTickEvent.Post | ClientEvents.tick")), s.toString());
    }
}
