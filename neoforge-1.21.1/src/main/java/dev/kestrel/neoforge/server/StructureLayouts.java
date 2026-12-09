package dev.kestrel.neoforge.server;

import dev.kestrel.neoforge.KestrelCommon;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Fast jigsaw structure layouts (villages, outposts, most mod structures). Vanilla keeps a
 * structure's free space as one shape and cuts every placed piece out of it, so each further
 * check gets slower; with many pool options that can take minutes for one structure. Kestrel
 * keeps the placed pieces as a box list instead: the same answers, so the same structures,
 * just much faster. A deterministic cap on piece checks per structure stops a broken pool
 * from running forever (same seed, same result). Switch: {@code /kestrel structures on|off}.
 */
public final class StructureLayouts {
    private StructureLayouts() {}

    public static volatile boolean enabled = true;
    public static volatile int maxChecks = 100_000;
    static final AtomicLong fastChecks = new AtomicLong();
    static final AtomicInteger capped = new AtomicInteger();

    public static void counted() {
        fastChecks.incrementAndGet();
    }

    public static void cappedLayout(Object piece) {
        capped.incrementAndGet();
        KestrelCommon.LOG.warn("Kestrel: a structure layout hit the limit of {} piece checks and was finished early, at {}",
                maxChecks, piece);
    }

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.FAST_STRUCTURE_LAYOUTS.get();
            maxChecks = KestrelConfig.STRUCTURE_PIECE_CHECKS.get();
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }

    static void setEnabled(boolean on) {
        enabled = on;
        try {
            KestrelConfig.FAST_STRUCTURE_LAYOUTS.set(on);
            KestrelConfig.FAST_STRUCTURE_LAYOUTS.save();
        } catch (IllegalStateException notLoaded) {
            // only for this session
        }
    }
}
