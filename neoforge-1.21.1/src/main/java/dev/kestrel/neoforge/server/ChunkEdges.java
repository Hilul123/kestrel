package dev.kestrel.neoforge.server;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * Edge guard: some block updates look into the next chunk. If that chunk isn't fully loaded right now (it is
 * still being generated or was just dropped while a player flies past), vanilla stops the whole server until it
 * is ready (Kestrel measured single waits up to 790 ms). Kestrel instead:
 * - flowing water/lava: retries the fluid tick a moment later (it then runs exactly as before),
 * - comparator signal updates from block entities (vaults, trial spawners, chests...): skips positions in
 *   chunks that aren't loaded (vanilla never updates comparators in unloaded chunks either).
 * Server thread only.
 */
public final class ChunkEdges {
    private ChunkEdges() {}

    public static volatile boolean enabled = true;
    static long fluidDeferred, signalSkipped;

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.on(KestrelConfig.EDGE_GUARD);
        } catch (IllegalStateException notLoaded) {
            // keep default
        }
    }

    /** True if the full chunk at these chunk coordinates is ready now (never waits). */
    private static boolean ready(ServerLevel level, int cx, int cz) {
        return level.getChunkSource().getChunkNow(cx, cz) != null;
    }

    /** Fluids look up to {@code reach} blocks sideways (water's slope search is 4). */
    public static boolean fluidMustWait(Level level, int x, int z, int reach) {
        if (!enabled || !(level instanceof ServerLevel server)) return false;
        int minX = (x - reach) >> 4, maxX = (x + reach) >> 4, minZ = (z - reach) >> 4, maxZ = (z + reach) >> 4;
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) {
                if (!ready(server, cx, cz)) {
                    fluidDeferred++;
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean signalSkip(Level level, int x, int z) {
        if (!enabled || !(level instanceof ServerLevel server)) return false;
        if (ready(server, x >> 4, z >> 4)) return false;
        signalSkipped++;
        return true;
    }

    static void resetStats() {
        fluidDeferred = signalSkipped = 0;
    }

    static String statsLine() {
        return String.format(java.util.Locale.ROOT,
                "chunk edge guard: %s; %d fluid ticks retried later, %d comparator updates into unloaded chunks skipped",
                enabled ? "on" : "off", fluidDeferred, signalSkipped);
    }
}
