package dev.kestrel.neoforge.server;

import dev.kestrel.neoforge.KestrelCommon;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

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

    // Diagnostics, reset when a profile starts.
    public static final LongAdder layouts = new LongAdder();
    public static final LongAdder checks = new LongAdder();
    public static final LongAdder fastCutOuts = new LongAdder();
    public static final LongAdder slowCutOuts = new LongAdder();
    public static final LongAdder templateLoads = new LongAdder();
    public static final LongAdder templateNanos = new LongAdder();
    public static final LongAdder heightSamples = new LongAdder();
    public static final LongAdder heightNanos = new LongAdder();

    public static void counted() {
        fastChecks.incrementAndGet();
    }

    static void resetStats() {
        fastChecks.set(0);
        capped.set(0);
        for (LongAdder a : new LongAdder[]{layouts, checks, fastCutOuts, slowCutOuts, templateLoads, templateNanos, heightSamples, heightNanos}) a.reset();
    }

    static String statsLine() {
        return String.format(java.util.Locale.ROOT,
                "structure layouts: fast mode %s; %d jigsaw layouts, %d piece checks (%d fast), %d pieces cut out fast, %d the vanilla way, %d hit the limit",
                enabled ? "on" : "off", layouts.sum(), checks.sum(), fastChecks.get(), fastCutOuts.sum(), slowCutOuts.sum(), capped.get());
    }

    static String costLine() {
        return String.format(java.util.Locale.ROOT,
                "structure helpers (worker time): %d structure templates loaded from disk, %.0f ms; %d terrain height samples, %.0f ms",
                templateLoads.sum(), templateNanos.sum() / 1e6, heightSamples.sum(), heightNanos.sum() / 1e6);
    }

    public static void cappedLayout(Object piece) {
        capped.incrementAndGet();
        KestrelCommon.LOG.warn("Kestrel: a structure layout hit the limit of {} piece checks and was finished early, at {}",
                maxChecks, piece);
    }

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.on(KestrelConfig.FAST_STRUCTURE_LAYOUTS);
            maxChecks = KestrelConfig.master() ? KestrelConfig.STRUCTURE_PIECE_CHECKS.get() : 0;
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
