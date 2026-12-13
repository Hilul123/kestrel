package dev.kestrel.neoforge.server;

/**
 * Singleplayer frame guard. The client reports each frame; when frames suddenly get much slower than
 * usual, Kestrel's world generation threads wait a little before each task (at most a few ms per task),
 * and predictive chunk loading pauses, so the render thread gets the CPU. Generation catches up as soon
 * as frames are fast again. Results are the same, only the timing changes. Only active with a client
 * (on a dedicated server nothing reports frames).
 */
public final class FrameGuard {
    private FrameGuard() {}

    static volatile boolean enabled = true;
    private static volatile boolean guarded;
    private static volatile long lastFrame;
    private static double fast = -1, baseline = -1; // ms, smoothed
    static long guardedFrames, frames;

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.on(KestrelConfig.FRAME_GUARD);
        } catch (IllegalStateException notLoaded) {
            // keep default
        }
        if (!enabled) guarded = false;
    }

    /** Render thread, once per frame, only while a singleplayer world is open. */
    public static void frame() {
        long now = System.nanoTime();
        long last = lastFrame;
        lastFrame = now;
        if (!enabled || last == 0) return;
        double ms = (now - last) / 1e6;
        if (ms > 1000) { // loading screen, pause menu freeze, alt-tab: start over
            fast = baseline = -1;
            guarded = false;
            return;
        }
        frames++;
        fast = fast < 0 ? ms : fast * 0.8 + ms * 0.2;
        boolean slow = baseline > 0 && fast > Math.max(20.0, baseline * 1.5);
        if (!slow) baseline = baseline < 0 ? ms : baseline * 0.99 + ms * 0.01; // learn "usual" only from normal frames
        guarded = slow;
        if (slow) guardedFrames++;
    }

    /** A world was closed: stop guarding. */
    public static void reset() {
        lastFrame = 0;
        fast = baseline = -1;
        guarded = false;
    }

    public static boolean guarded() {
        return guarded && System.nanoTime() - lastFrame < 500_000_000L; // no frames for 0.5 s = nothing to protect
    }

    /** Worldgen worker, before each task: wait up to 8 ms while frames are slow. */
    static void pauseIfNeeded() {
        for (int i = 0; i < 4 && guarded(); i++) {
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    static String statsLine() {
        return String.format(java.util.Locale.ROOT, "frame guard: %s; %d of %d frames slow enough to hold back world generation",
                enabled ? "on" : "off", guardedFrames, frames);
    }

    static void resetStats() {
        guardedFrames = frames = 0;
    }
}
