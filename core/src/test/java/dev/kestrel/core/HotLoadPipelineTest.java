package dev.kestrel.core;

import dev.kestrel.core.classify.HotLoadTier;
import dev.kestrel.core.deps.LoadedMod;
import dev.kestrel.core.pipeline.ModStatus;
import dev.kestrel.core.pipeline.GameBridge;
import dev.kestrel.core.pipeline.GameState;
import dev.kestrel.core.pipeline.HotLoadPipeline;
import dev.kestrel.core.pipeline.HotMod;
import dev.kestrel.core.pipeline.Notice;
import dev.kestrel.core.sched.BudgetedTask;
import dev.kestrel.core.sched.MainThreadBudgetExecutor;
import dev.kestrel.core.sched.WorkerPool;
import dev.kestrel.core.watch.ModsDirectoryWatcher.Change;
import dev.kestrel.core.watch.ModsDirectoryWatcher.Kind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;

import static org.junit.jupiter.api.Assertions.*;

class HotLoadPipelineTest {
    @TempDir Path mods;
    @TempDir Path cache;

    /** Stands in for the NeoForge integration: records what it was asked to do. */
    static final class FakeBridge implements GameBridge {
        volatile GameState state = GameState.IN_WORLD;
        final Map<String, LoadedMod> loaded = new ConcurrentHashMap<>(Map.of(
                "minecraft", LoadedMod.atStartup("minecraft", "26.3"),
                "neoforge", LoadedMod.atStartup("neoforge", "26.3.0.100")));
        final List<Notice> notices = new CopyOnWriteArrayList<>();
        final List<String> log = new CopyOnWriteArrayList<>();
        volatile Thread mainThread;
        volatile HotLoadTier maxTier = HotLoadTier.MAIN_MENU;

        public HotLoadTier maxSupportedTier() { return maxTier; }

        public GameState state() { return state; }
        public Map<String, LoadedMod> loadedMods() { return Map.copyOf(loaded); }
        public ClassLoader gameClassLoader() { return getClass().getClassLoader(); }
        public void notify(Notice n) { notices.add(n); }

        public List<BudgetedTask> activationSteps(HotMod mod) {
            String id = mod.primaryModId();
            return List.of(
                    BudgetedTask.once(() -> {
                        assertSame(mainThread, Thread.currentThread(), "activation must run on the game thread");
                        // "Construct" the mod: call into the freshly loaded class.
                        Class<?> main = Class.forName(TestJars.mainClass(id).replace('/', '.'), true, mod.classLoader());
                        log.add((String) main.getMethod("hello").invoke(null));
                    }),
                    BudgetedTask.once(() -> loaded.put(id, new LoadedMod(id,
                            mod.classification().jar().mods().get(0).version(), true, mod.tier()))));
        }

        public List<BudgetedTask> deactivationSteps(HotMod mod) {
            return List.of(BudgetedTask.once(() -> {
                loaded.remove(mod.primaryModId());
                log.add("unloaded " + mod.primaryModId());
            }));
        }

        boolean said(String fragment) { return notices.stream().anyMatch(n -> n.message().contains(fragment)); }
    }

    final FakeBridge bridge = new FakeBridge();
    final ExecutorService workers = WorkerPool.create(2);
    final MainThreadBudgetExecutor main = new MainThreadBudgetExecutor(2_000_000);
    HotLoadPipeline pipeline;

    HotLoadPipeline pipeline() {
        bridge.mainThread = Thread.currentThread();
        return pipeline = new HotLoadPipeline(bridge, workers, main, cache);
    }

    /** Pretend to be the game loop: run main-thread slices until the pipeline is done. */
    void tickUntil(CompletableFuture<?> f) {
        long deadline = System.currentTimeMillis() + 10_000;
        while (!f.isDone()) {
            main.runSlice();
            Thread.onSpinWait();
            if (System.currentTimeMillis() > deadline) fail("pipeline did not finish");
        }
        f.join();
    }

    @AfterEach
    void close() {
        if (pipeline != null) pipeline.close();
        workers.shutdownNow();
    }

    @Test
    void clientModLoadsLiveWhileInWorld() throws Exception {
        HotLoadPipeline p = pipeline();
        Path jar = TestJars.mod("zoom").clientDist().writeTo(mods);
        tickUntil(p.onChanges(List.of(new Change(Kind.ADDED, jar))));

        assertEquals(List.of("hi from zoom 1.0.0"), bridge.log);
        assertTrue(bridge.loaded.containsKey("zoom"));
        assertEquals(1, p.activeMods().size());
        assertTrue(bridge.said("Loaded ZOOM (live)"), bridge.notices.toString());
    }

    @Test
    void contentModWaitsForTitleScreen() throws Exception {
        HotLoadPipeline p = pipeline();
        Path jar = TestJars.mod("blocks").references("net/neoforged/neoforge/registries/DeferredRegister").writeTo(mods);
        tickUntil(p.onChanges(List.of(new Change(Kind.ADDED, jar))));
        assertTrue(bridge.log.isEmpty());
        assertTrue(bridge.said("will load when you return to the title screen"));
        assertEquals(1, p.pendingJars().size());

        bridge.state = GameState.ON_SERVER;
        tickUntil(p.onStateChanged());
        assertTrue(bridge.log.isEmpty(), "still not allowed on a server");

        bridge.state = GameState.MAIN_MENU;
        tickUntil(p.onStateChanged());
        assertEquals(List.of("hi from blocks 1.0.0"), bridge.log);
        assertEquals(HotLoadTier.MAIN_MENU, bridge.loaded.get("blocks").tier());
        assertTrue(p.pendingJars().isEmpty());
    }

    @Test
    void tiersTheBridgeCannotHandleWaitForRestart() throws Exception {
        HotLoadPipeline p = pipeline();
        bridge.maxTier = HotLoadTier.LIVE;
        bridge.state = GameState.MAIN_MENU;
        Path jar = TestJars.mod("blocks").references("net/neoforged/neoforge/registries/DeferredRegister").writeTo(mods);
        tickUntil(p.onChanges(List.of(new Change(Kind.ADDED, jar))));
        assertTrue(bridge.log.isEmpty());
        assertTrue(bridge.said("can't load this kind of mod without a restart yet"), bridge.notices.toString());
    }

    @Test
    void mixinModIsDeferredToNextLaunch() throws Exception {
        HotLoadPipeline p = pipeline();
        bridge.state = GameState.MAIN_MENU;
        Path jar = TestJars.mod("sodiumish").clientDist().mixin("s.mixins.json").writeTo(mods);
        tickUntil(p.onChanges(List.of(new Change(Kind.ADDED, jar))));
        assertTrue(bridge.log.isEmpty());
        assertTrue(bridge.said("will load next time you start the game"), bridge.notices.toString());
        assertTrue(p.pendingJars().isEmpty());
    }

    @Test
    void liveModCanBeRemovedAndUpgraded() throws Exception {
        HotLoadPipeline p = pipeline();
        Path v1 = TestJars.mod("zoom").clientDist().writeTo(mods);
        tickUntil(p.onChanges(List.of(new Change(Kind.ADDED, v1))));

        // Upgrade: new jar with the same mod id replaces the old one in place.
        Path v2 = TestJars.mod("zoom").version("1.1.0").clientDist().writeTo(mods);
        tickUntil(p.onChanges(List.of(new Change(Kind.ADDED, v2))));
        assertEquals(List.of("hi from zoom 1.0.0", "unloaded zoom", "hi from zoom 1.1.0"), bridge.log);
        assertEquals("1.1.0", bridge.loaded.get("zoom").version());

        tickUntil(p.onChanges(List.of(new Change(Kind.REMOVED, v2))));
        assertFalse(bridge.loaded.containsKey("zoom"));
        assertTrue(p.activeMods().isEmpty());
    }

    @Test
    void missingDependencyWaitsUntilItArrives() throws Exception {
        HotLoadPipeline p = pipeline();
        // Depends on a mod that is not present: resolver blocks it before any class is loaded.
        Path jar = TestJars.mod("addon").clientDist().dependsOn("jei", "required", "*", "CLIENT").writeTo(mods);
        tickUntil(p.onChanges(List.of(new Change(Kind.ADDED, jar))));
        assertTrue(bridge.said("missing required mod 'jei'"), bridge.notices.toString());
        assertTrue(bridge.log.isEmpty());

        // Adding the dependency later lets the waiting jar through in the same batch.
        Path jei = TestJars.mod("jei").clientDist().writeTo(mods);
        tickUntil(p.onChanges(List.of(new Change(Kind.ADDED, jei))));
        assertEquals(List.of("hi from jei 1.0.0", "hi from addon 1.0.0"), bridge.log);
    }

    static ModStatus statusOf(HotLoadPipeline p, String name) {
        return p.status().join().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void statusListsLoadedWaitingAndRestartMods() throws Exception {
        HotLoadPipeline p = pipeline();
        tickUntil(p.onChanges(List.of(
                new Change(Kind.ADDED, TestJars.mod("zoom").clientDist().writeTo(mods)),
                new Change(Kind.ADDED, TestJars.mod("blocks").references("net/neoforged/neoforge/registries/DeferredRegister").writeTo(mods)),
                new Change(Kind.ADDED, TestJars.mod("sodiumish").clientDist().mixin("s.mixins.json").writeTo(mods)),
                new Change(Kind.ADDED, TestJars.mod("addon").clientDist().dependsOn("jei", "required", "*", "CLIENT").writeTo(mods)))));

        assertEquals(4, p.status().join().size(), p.status().join().toString());
        ModStatus zoom = statusOf(p, "ZOOM");
        assertEquals(ModStatus.State.LOADED, zoom.state());
        assertTrue(zoom.canUnload());
        assertEquals(ModStatus.State.WAITING, statusOf(p, "BLOCKS").state());
        assertEquals(ModStatus.State.NEXT_LAUNCH, statusOf(p, "SODIUMISH").state());
        ModStatus addon = statusOf(p, "ADDON");
        assertEquals(ModStatus.State.FAILED, addon.state());
        assertTrue(addon.detail().contains("jei"), addon.detail());

        // Once the dependency arrives the failure entry goes away.
        tickUntil(p.onChanges(List.of(new Change(Kind.ADDED, TestJars.mod("jei").clientDist().writeTo(mods)))));
        assertEquals(ModStatus.State.LOADED, statusOf(p, "ADDON").state());
    }

    @Test
    void liveModCanBeSwitchedOffFromTheScreen() throws Exception {
        HotLoadPipeline p = pipeline();
        Path jar = TestJars.mod("zoom").clientDist().writeTo(mods);
        tickUntil(p.onChanges(List.of(new Change(Kind.ADDED, jar))));

        tickUntil(p.requestUnload(jar));
        assertTrue(p.requestUnload(jar).join() == false, "second unload is a no-op");
        assertFalse(bridge.loaded.containsKey("zoom"));
        assertEquals(ModStatus.State.NEXT_LAUNCH, statusOf(p, "ZOOM").state());

        // Touching the jar again loads it again.
        tickUntil(p.onChanges(List.of(new Change(Kind.CHANGED, jar))));
        assertEquals(ModStatus.State.LOADED, statusOf(p, "ZOOM").state());
    }
}
