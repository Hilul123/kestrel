package dev.kestrel.neoforge;

import dev.kestrel.core.pipeline.GameState;
import dev.kestrel.core.pipeline.HotLoadPipeline;
import dev.kestrel.core.sched.MainThreadBudgetExecutor;
import dev.kestrel.core.sched.WorkerPool;
import dev.kestrel.core.watch.ModsDirectoryWatcher;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/** Wires the core pipeline into the running client. */
final class KestrelClient {
    /** Game-thread time Kestrel may use per tick while switching a mod on or off. */
    private static final long BUDGET_NANOS = 2_000_000;

    private static KestrelClient instance;

    private final NeoForgeBridge bridge;
    private final MainThreadBudgetExecutor mainThread = new MainThreadBudgetExecutor(BUDGET_NANOS);
    private final HotLoadPipeline pipeline;
    private GameState lastState;
    private int ticks;

    private KestrelClient(Path cacheDir) {
        ExecutorService workers = WorkerPool.create(WorkerPool.defaultSize());
        this.bridge = new NeoForgeBridge();
        this.pipeline = new HotLoadPipeline(bridge, workers, mainThread, cacheDir);
    }

    static KestrelClient instance() {
        return instance;
    }

    HotLoadPipeline pipeline() {
        return pipeline;
    }

    /** Runs on the game thread once loading has finished. */
    static void start() {
        if (instance != null) return;
        if (!dev.kestrel.neoforge.server.KestrelConfig.master()) {
            KestrelMod.LOG.info("Kestrel is switched off (config general.enabled = false)");
            return;
        }
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.client.event.RenderFrameEvent.Pre.class,
                e -> dev.kestrel.neoforge.client.RenderFixes.newFrame());
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.client.event.RenderFrameEvent.Post.class, e -> {
            if (net.minecraft.client.Minecraft.getInstance().hasSingleplayerServer()) dev.kestrel.neoforge.server.FrameGuard.frame();
            else dev.kestrel.neoforge.server.FrameGuard.reset();
        });
        Path mods = FMLPaths.MODSDIR.get();
        Path cache = FMLPaths.GAMEDIR.get().resolve(".kestrel").resolve("nested");
        KestrelClient client = new KestrelClient(cache);
        ModsDirectoryWatcher watcher = new ModsDirectoryWatcher(mods);
        try {
            watcher.baseline();
        } catch (IOException e) {
            KestrelMod.LOG.error("Kestrel can't read the mods folder {}; hot-loading is off", mods, e);
            return;
        }
        instance = client;
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, e -> client.tick());
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "kestrel-watcher");
            t.setDaemon(true);
            return t;
        });
        watcher.start(scheduler, 500, changes -> {
            if (!dev.kestrel.neoforge.server.KestrelConfig.master()) return; // switched off: ignore the mods folder
            KestrelMod.LOG.info("Kestrel: mods folder changed: {}", changes);
            client.pipeline.onChanges(changes).exceptionally(t -> {
                KestrelMod.LOG.error("Kestrel: error handling mods folder change", t);
                return null;
            });
        });
        KestrelMod.LOG.info("Kestrel is watching {} for new mods", mods);
    }

    private void tick() {
        Minecraft mc = Minecraft.getInstance();
        while (KestrelMod.OPEN_SCREEN.consumeClick())
            if (!(mc.screen instanceof KestrelScreen)) mc.setScreen(new KestrelScreen(mc.screen));
        GameState now = bridge.refreshState();
        if (now != lastState) {
            lastState = now;
            pipeline.onStateChanged();
        }
        mainThread.runSlice();
        Profiler.tick();
        if (++ticks % 40 == 0) {
            try {
                bridge.refreshGuards();
            } catch (RuntimeException e) {
                KestrelMod.LOG.warn("Kestrel: couldn't refresh crash guards", e);
            }
        }
    }
}
