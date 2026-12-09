package dev.kestrel.neoforge.server;

import dev.kestrel.neoforge.KestrelCommon;
import dev.kestrel.core.server.AreaLocks;
import net.minecraft.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Runs single-chunk generation steps on the worker pool instead of the one-at-a-time queue. */
public final class ParallelWorldgen {
    private ParallelWorldgen() {}

    public enum Step { STRUCTURE_STARTS, SURFACE, CARVERS }

    static volatile boolean enabled = true;
    static volatile boolean structureStarts = true;
    static volatile boolean features = false;
    private static final AreaLocks LOCKS = new AreaLocks(4096);

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.PARALLEL_WORLDGEN.get();
            structureStarts = KestrelConfig.PARALLEL_STRUCTURE_STARTS.get();
            features = KestrelConfig.PARALLEL_FEATURES.get();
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

    static void setFeatures(boolean on) {
        features = on;
        try {
            KestrelConfig.PARALLEL_FEATURES.set(on);
            KestrelConfig.PARALLEL_FEATURES.save();
        } catch (IllegalStateException notLoaded) {
            // only for this session
        }
    }

    /** Features: in parallel, but never two chunks whose areas ({@code radius}) share a chunk. */
    public static CompletableFuture<ChunkAccess> runLocked(ChunkPos pos, int radius, Supplier<CompletableFuture<ChunkAccess>> work) {
        if (!enabled || !features) return work.get();
        Supplier<CompletableFuture<ChunkAccess>> locked = () -> {
            try (AreaLocks.Held ignored = LOCKS.lock(pos.x, pos.z, radius)) {
                return work.get();
            }
        };
        try {
            return CompletableFuture.supplyAsync(locked, Util.backgroundExecutor()).thenCompose(f -> f);
        } catch (RuntimeException rejected) {
            return work.get();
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
