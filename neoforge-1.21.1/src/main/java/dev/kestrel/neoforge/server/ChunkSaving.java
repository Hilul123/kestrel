package dev.kestrel.neoforge.server;

import net.neoforged.neoforge.server.ServerLifecycleHooks;

/** Time budget for vanilla's "save changed chunks early" step (see EagerSaveMixin). Server thread only. */
public final class ChunkSaving {
    private ChunkSaving() {}

    static volatile boolean enabled = true;
    static volatile int budgetMicros = 3000;
    private static int tick = -1;
    private static long spentNanos;
    static long saved, deferred;

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.on(KestrelConfig.SAVE_BUDGET);
            budgetMicros = KestrelConfig.SAVE_BUDGET_MS.get() * 1000;
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }

    public static boolean mayEagerSave() {
        if (!enabled) return true;
        var server = ServerLifecycleHooks.getCurrentServer();
        int now = server == null ? 0 : server.getTickCount();
        if (now != tick) {
            tick = now;
            spentNanos = 0;
        }
        if (spentNanos >= budgetMicros * 1000L) {
            deferred++;
            return false;
        }
        return true;
    }

    public static void spent(long nanos, boolean didSave) {
        spentNanos += nanos;
        if (didSave) saved++;
    }

    static void resetStats() {
        saved = deferred = 0;
    }

    static String statsLine() {
        return String.format(java.util.Locale.ROOT, "early chunk saves: %s; %d saved, %d moved to a later tick",
                enabled ? "budget " + budgetMicros / 1000 + " ms per tick" : "vanilla", saved, deferred);
    }
}
