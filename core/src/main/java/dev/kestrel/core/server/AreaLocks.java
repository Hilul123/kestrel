package dev.kestrel.core.server;

import java.util.Arrays;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Locks square areas of chunks so that two jobs whose areas share a chunk never run at the same
 * time, while jobs far apart run in parallel. Chunks map onto a fixed set of stripes; stripes are
 * always taken in ascending order, so there are no deadlocks. A stripe collision only costs a
 * little parallelism.
 */
public final class AreaLocks {
    private final ReentrantLock[] stripes;

    public AreaLocks(int stripeCount) {
        stripes = new ReentrantLock[Integer.highestOneBit(Math.max(16, stripeCount))];
        for (int i = 0; i < stripes.length; i++) stripes[i] = new ReentrantLock();
    }

    /** A held area; close it to release. */
    public interface Held extends AutoCloseable {
        @Override
        void close();
    }

    public int stripe(int x, int z) {
        int h = x * 0x9E3779B1 ^ z * 0x85EBCA77;
        h ^= h >>> 15;
        return h & (stripes.length - 1);
    }

    /** Blocks until every chunk within {@code radius} of (x, z) is free, then holds them. */
    public Held lock(int x, int z, int radius) {
        int side = 2 * radius + 1;
        int[] ids = new int[side * side];
        int n = 0;
        for (int dx = -radius; dx <= radius; dx++)
            for (int dz = -radius; dz <= radius; dz++) ids[n++] = stripe(x + dx, z + dz);
        Arrays.sort(ids);
        int unique = 0;
        for (int i = 0; i < ids.length; i++) if (i == 0 || ids[i] != ids[i - 1]) ids[unique++] = ids[i];
        int[] held = Arrays.copyOf(ids, unique);
        int got = 0;
        try {
            for (int id : held) {
                stripes[id].lock();
                got++;
            }
        } catch (Throwable t) {
            for (int i = got - 1; i >= 0; i--) stripes[held[i]].unlock();
            throw t;
        }
        return () -> {
            for (int i = held.length - 1; i >= 0; i--) stripes[held[i]].unlock();
        };
    }
}
