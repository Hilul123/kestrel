package dev.kestrel.core.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class AreaLocksTest {
    @Test
    void overlappingAreasNeverRunTogether() throws Exception {
        AreaLocks locks = new AreaLocks(64); // few stripes: lots of collisions too
        ConcurrentHashMap<Long, AtomicInteger> inUse = new ConcurrentHashMap<>();
        AtomicBoolean clash = new AtomicBoolean();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> jobs = new ArrayList<>();
        for (int i = 0; i < 2000; i++) {
            int x = (i * 7) % 9, z = (i * 13) % 9;
            jobs.add(pool.submit(() -> {
                try (AreaLocks.Held ignored = locks.lock(x, z, 1)) {
                    for (int dx = -1; dx <= 1; dx++)
                        for (int dz = -1; dz <= 1; dz++)
                            if (inUse.computeIfAbsent(key(x + dx, z + dz), k -> new AtomicInteger()).incrementAndGet() > 1)
                                clash.set(true);
                    Thread.onSpinWait();
                    for (int dx = -1; dx <= 1; dx++)
                        for (int dz = -1; dz <= 1; dz++) inUse.get(key(x + dx, z + dz)).decrementAndGet();
                }
            }));
        }
        for (Future<?> f : jobs) f.get(30, TimeUnit.SECONDS);
        pool.shutdown();
        assertFalse(clash.get());
    }

    @Test
    void farApartAreasRunInParallel() throws Exception {
        AreaLocks locks = new AreaLocks(4096);
        // find two far-apart areas whose stripes don't collide
        int bx = 1000;
        while (collides(locks, 0, 0, bx, 0)) bx++;
        try (AreaLocks.Held a = locks.lock(0, 0, 1)) {
            int far = bx;
            var t = Executors.newSingleThreadExecutor().submit(() -> {
                try (AreaLocks.Held b = locks.lock(far, 0, 1)) {
                    return true;
                }
            });
            assertTrue(t.get(5, TimeUnit.SECONDS));
        }
    }

    private static boolean collides(AreaLocks l, int ax, int az, int bx, int bz) {
        for (int i = -1; i <= 1; i++)
            for (int j = -1; j <= 1; j++)
                for (int k = -1; k <= 1; k++)
                    for (int m = -1; m <= 1; m++)
                        if (l.stripe(ax + i, az + j) == l.stripe(bx + k, bz + m)) return true;
        return false;
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }
}
