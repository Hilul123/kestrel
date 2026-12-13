package dev.kestrel.neoforge.jei;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

/**
 * Experimental: JEI normally builds everything (ingredients, all recipes, its runtime) on the render thread right
 * after joining a world. In ATM10 that freezes the game for ~45 s, during which you can't move and can take damage.
 * With this on, Kestrel runs that same start on a background thread: the game keeps running and JEI appears
 * when it's done. A restart or disconnect waits for a running start to finish first, so JEI never runs twice.
 */
public final class JeiBackgroundStart {
    private JeiBackgroundStart() {}

    private static final Logger LOG = LogUtils.getLogger();
    public static volatile boolean enabled = false;
    private static Thread running;

    /** Called instead of JeiStarter.start() on the render thread. */
    public static synchronized void start(Runnable original) {
        waitForRunning();
        if (!enabled) {
            original.run();
            return;
        }
        long t0 = System.nanoTime();
        Thread t = new Thread(() -> {
            Throwable error = null;
            try {
                original.run();
            } catch (Throwable e) {
                error = e;
                LOG.error("Kestrel: JEI background start failed", e);
            }
            double secs = (System.nanoTime() - t0) / 1e9;
            LOG.info("Kestrel: JEI started in the background in {} s", String.format(java.util.Locale.ROOT, "%.1f", secs));
            boolean failed = error != null;
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (mc.player != null) mc.player.displayClientMessage(Component.literal(failed
                        ? "Kestrel: JEI failed to start in the background (see log). Turn off clientFixes.jeiBackgroundStart."
                        : String.format(java.util.Locale.ROOT, "Kestrel: JEI is ready (loaded in the background in %.0f s).", secs)), false);
            });
        }, "Kestrel JEI loader");
        t.setDaemon(true);
        running = t;
        t.start();
    }

    /** Called before JeiStarter.stop(): a stop must not overlap a start that is still running. */
    public static synchronized void beforeStop() {
        waitForRunning();
    }

    private static void waitForRunning() {
        Thread t = running;
        if (t == null || t == Thread.currentThread()) return;
        if (t.isAlive()) LOG.info("Kestrel: waiting for JEI's background start to finish");
        try {
            t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        running = null;
    }
}
