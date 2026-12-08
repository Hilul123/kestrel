package dev.kestrel.core.sched;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Background threads for scanning, class preloading and resource parsing. Sized to leave
 * cores free for the game thread, the render thread and the integrated server.
 */
public final class WorkerPool {
    private WorkerPool() {}

    public static int defaultSize() {
        return Math.max(1, Runtime.getRuntime().availableProcessors() - 3);
    }

    public static ExecutorService create(int threads) {
        AtomicInteger n = new AtomicInteger();
        ThreadFactory tf = r -> {
            Thread t = new Thread(r, "kestrel-worker-" + n.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            return t;
        };
        return Executors.newFixedThreadPool(threads, tf);
    }
}
