package dev.kestrel.neoforge.client;

import net.minecraft.client.Minecraft;

/**
 * What the client can tell about any server, with or without Kestrel on it: the server's real
 * tick rate (from the game time in the time packets it sends every second), how fast chunks
 * arrive, and how long ago the server last sent a time update (a frozen server stops sending).
 */
public final class ClientServerHealth {
    private ClientServerHealth() {}

    private static final int SAMPLES = 64;
    private static final long[] gameTimes = new long[SAMPLES];
    private static final long[] arrivals = new long[SAMPLES];
    private static int timeCount;
    private static final long[] chunkTimes = new long[4096];
    private static int chunkCount;

    public static synchronized void reset() {
        timeCount = 0;
        chunkCount = 0;
    }

    /** Called for every time packet, on the network thread and again on the main thread. */
    public static synchronized void time(long gameTime) {
        if (timeCount > 0 && gameTimes[(timeCount - 1) % SAMPLES] == gameTime) return;
        gameTimes[timeCount % SAMPLES] = gameTime;
        arrivals[timeCount % SAMPLES] = System.nanoTime();
        timeCount++;
    }

    public static void chunk() {
        if (!Minecraft.getInstance().isSameThread()) return; // counted once, when it is applied
        synchronized (ClientServerHealth.class) {
            chunkTimes[chunkCount++ % chunkTimes.length] = System.nanoTime();
        }
    }

    /** Server ticks per second over about the last {@code seconds}, or NaN while there is too little data. */
    public static synchronized double tps(int seconds) {
        if (timeCount < 3) return Double.NaN;
        int newest = (timeCount - 1) % SAMPLES;
        long now = System.nanoTime();
        int oldestIndex = -1;
        for (int i = timeCount - 2; i >= Math.max(0, timeCount - SAMPLES); i--) {
            oldestIndex = i;
            if (now - arrivals[i % SAMPLES] >= seconds * 1_000_000_000L) break;
        }
        int oldest = oldestIndex % SAMPLES;
        double span = (arrivals[newest] - arrivals[oldest]) / 1e9;
        if (span < 2) return Double.NaN;
        // If updates stopped, the time since the last one counts too (the server is frozen).
        double waiting = Math.max(0, (now - arrivals[newest]) / 1e9 - 1.5);
        return Math.min(20.0, (gameTimes[newest] - gameTimes[oldest]) / (span + waiting));
    }

    public static synchronized double secondsSinceUpdate() {
        if (timeCount == 0) return Double.NaN;
        return (System.nanoTime() - arrivals[(timeCount - 1) % SAMPLES]) / 1e9;
    }

    public static synchronized double chunksPerSecond(int seconds) {
        long now = System.nanoTime(), from = now - seconds * 1_000_000_000L;
        int n = 0;
        for (int i = chunkCount - 1; i >= Math.max(0, chunkCount - chunkTimes.length); i--) {
            if (chunkTimes[i % chunkTimes.length] < from) break;
            n++;
        }
        return n / (double) seconds;
    }
}
