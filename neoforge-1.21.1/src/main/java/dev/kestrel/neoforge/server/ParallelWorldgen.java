package dev.kestrel.neoforge.server;

import dev.kestrel.neoforge.KestrelCommon;
import net.minecraft.Util;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Runs single-chunk generation steps on the worker pool instead of the one-at-a-time queue. */
public final class ParallelWorldgen {
    private ParallelWorldgen() {}

    public enum Step { STRUCTURE_STARTS, SURFACE, CARVERS }

    static volatile boolean enabled = true;
    static volatile boolean structureStarts = true;

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.PARALLEL_WORLDGEN.get();
            structureStarts = KestrelConfig.PARALLEL_STRUCTURE_STARTS.get();
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }

    static void setEnabled(boolean on) {
        enabled = on;
        try {
            KestrelConfig.PARALLEL_WORLDGEN.set(on);
            KestrelConfig.PARALLEL_WORLDGEN.save();
        } catch (IllegalStateException notLoaded) {
            // only for this session
        }
    }

    public static CompletableFuture<ChunkAccess> run(Step step, Supplier<CompletableFuture<ChunkAccess>> work) {
        if (!enabled || (step == Step.STRUCTURE_STARTS && !structureStarts)) return work.get();
        try {
            return CompletableFuture.supplyAsync(work, Util.backgroundExecutor()).thenCompose(f -> f);
        } catch (RuntimeException rejected) {
            // pool shutting down: run it here as vanilla would
            KestrelCommon.LOG.debug("Kestrel: worker pool refused a generation step, running it inline", rejected);
            return work.get();
        }
    }
}
