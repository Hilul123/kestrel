package dev.kestrel.neoforge.server;

import dev.kestrel.neoforge.KestrelCommon;
import dev.kestrel.core.server.AreaLocks;
import dev.kestrel.core.server.WorkerCount;
import net.neoforged.fml.loading.FMLEnvironment;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Runs single-chunk generation steps on the worker pool instead of the one-at-a-time queue. */
public final class ParallelWorldgen {
    private ParallelWorldgen() {}

    public enum Step { STRUCTURE_STARTS, SURFACE, CARVERS }

    static volatile boolean enabled = true;
    static volatile boolean structureStarts = true;
    static volatile boolean features = false;
    private static final AreaLocks LOCKS = new AreaLocks(4096);
    private static volatile ExecutorService pool;

    /**
     * Kestrel's own worker pool with lower priority, so generation never takes the cores the
     * server thread (and in singleplayer the client) needs. Size is fixed at first use.
     */
    private static final Executor GUARDED = r -> poolService().execute(() -> {
        FrameGuard.pauseIfNeeded();
        r.run();
    });

    /** The pool, with the singleplayer frame guard in front of each task. */
    static Executor pool() {
        return GUARDED;
    }

    private static ExecutorService poolService() {
        ExecutorService p = pool;
        if (p != null) return p;
        synchronized (ParallelWorldgen.class) {
            if (pool == null) {
                int configured = 0;
                try {
                    configured = KestrelConfig.WORLDGEN_THREADS.get();
                } catch (IllegalStateException notLoaded) {
                    // automatic
                }
                int n = WorkerCount.worldgenThreads(configured, Runtime.getRuntime().availableProcessors(),
                        FMLEnvironment.dist.isClient());
                AtomicInteger id = new AtomicInteger();
                pool = Executors.newFixedThreadPool(n, r -> {
                    Thread t = new Thread(r, "Kestrel Worldgen #" + id.incrementAndGet());
                    t.setDaemon(true);
                    t.setPriority(Thread.NORM_PRIORITY - 1);
                    return t;
                });
                threads = n;
                KestrelCommon.LOG.info("Kestrel: parallel world generation uses {} threads", n);
            }
            return pool;
        }
    }

    static volatile int threads;
    static volatile int chunkLoads = 4;

    /** Replaces vanilla's limit of 4 chunks loading/generating at once around players. */
    public static int concurrentChunkLoads(int vanilla) {
        int configured = 0;
        boolean on = true;
        try {
            configured = KestrelConfig.CHUNK_LOADS.get();
            on = KestrelConfig.on(KestrelConfig.PARALLEL_WORLDGEN);
        } catch (IllegalStateException notLoaded) {
            // automatic
        }
        if (!on) return chunkLoads = vanilla;
        int n = configured > 0 ? configured : Math.max(vanilla, 4 * WorkerCount.worldgenThreads(0,
                Runtime.getRuntime().availableProcessors(), FMLEnvironment.dist.isClient()));
        return chunkLoads = n;
    }

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.on(KestrelConfig.PARALLEL_WORLDGEN);
            structureStarts = KestrelConfig.on(KestrelConfig.PARALLEL_STRUCTURE_STARTS);
            features = KestrelConfig.on(KestrelConfig.PARALLEL_FEATURES);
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
            return CompletableFuture.supplyAsync(locked, pool()).thenCompose(f -> f);
        } catch (RuntimeException rejected) {
            return work.get();
        }
    }

    public static CompletableFuture<ChunkAccess> run(Step step, Supplier<CompletableFuture<ChunkAccess>> work) {
        if (!enabled || (step == Step.STRUCTURE_STARTS && !structureStarts)) return work.get();
        try {
            return CompletableFuture.supplyAsync(work, pool()).thenCompose(f -> f);
        } catch (RuntimeException rejected) {
            // pool shutting down: run it here as vanilla would
            KestrelCommon.LOG.debug("Kestrel: worker pool refused a generation step, running it inline", rejected);
            return work.get();
        }
    }
}
