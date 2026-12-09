package dev.kestrel.core.pipeline;

import dev.kestrel.core.classify.Classification;
import dev.kestrel.core.classify.HotLoadClassifier;
import dev.kestrel.core.classify.HotLoadTier;
import dev.kestrel.core.deps.DependencyResolver;
import dev.kestrel.core.deps.LoadPlan;
import dev.kestrel.core.load.HotModClassLoader;
import dev.kestrel.core.load.LeakCheck;
import dev.kestrel.core.metadata.DependencyInfo;
import dev.kestrel.core.metadata.ModEntry;
import dev.kestrel.core.metadata.ModJarScanner;
import dev.kestrel.core.sched.BudgetedTask;
import dev.kestrel.core.sched.MainThreadBudgetExecutor;
import dev.kestrel.core.watch.ModsDirectoryWatcher.Change;
import dev.kestrel.core.watch.ModsDirectoryWatcher.Kind;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Turns "a jar appeared in the mods folder" into "the mod is running", without blocking the
 * game thread:
 *
 * <ol>
 *   <li>scan + classify the jar on worker threads,</li>
 *   <li>resolve dependencies against what is already running,</li>
 *   <li>wait until the game is in a state that allows the jar's tier,</li>
 *   <li>build its class loader and define all its classes on a worker thread,</li>
 *   <li>hand the bridge's activation steps to the game thread, a few milliseconds per tick.</li>
 * </ol>
 *
 * All decisions run on one control thread, so the pipeline's own state needs no locking.
 */
public final class HotLoadPipeline implements AutoCloseable {

    private final GameBridge bridge;
    private final ExecutorService workers;
    private final MainThreadBudgetExecutor mainThread;
    private final Path nestedCacheDir;
    private final ExecutorService control = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kestrel-control");
        t.setDaemon(true);
        return t;
    });

    private final ModJarScanner scanner = new ModJarScanner();
    private final HotLoadClassifier classifier = new HotLoadClassifier();
    private final DependencyResolver resolver = new DependencyResolver();

    /** Jars waiting for a game state that allows them (or for a missing dependency). */
    private final Map<Path, Classification> pending = new LinkedHashMap<>();
    /** Jars loaded after startup, by path. */
    private final Map<Path, HotMod> active = new LinkedHashMap<>();
    /** Jars that won't load this session (restart-only or failed), with the reason, for the status screen. */
    private final Map<Path, ModStatus> parked = new LinkedHashMap<>();
    /** Messages already shown, so a waiting jar does not toast every tick. */
    private final Set<String> told = new HashSet<>();
    private final AtomicBoolean busy = new AtomicBoolean();

    public HotLoadPipeline(GameBridge bridge, ExecutorService workers, MainThreadBudgetExecutor mainThread,
                           Path nestedCacheDir) {
        this.bridge = bridge;
        this.workers = workers;
        this.mainThread = mainThread;
        this.nestedCacheDir = nestedCacheDir;
    }

    /** True while a mod is being switched on or off; the bridge should hold world joins until it clears. */
    public boolean isBusy() { return busy.get(); }

    public CompletableFuture<Void> onChanges(List<Change> changes) {
        return CompletableFuture.runAsync(() -> handleChanges(changes), control);
    }

    /** Call when the player moves between menu, world and server, or a reload finishes. */
    public CompletableFuture<Void> onStateChanged() {
        return CompletableFuture.runAsync(this::evaluate, control);
    }

    public List<HotMod> activeMods() {
        return CompletableFuture.supplyAsync(() -> List.copyOf(active.values()), control).join();
    }

    /** Everything Kestrel knows about jars added after startup, for the status screen. */
    public CompletableFuture<List<ModStatus>> status() {
        return CompletableFuture.supplyAsync(() -> {
            List<ModStatus> out = new ArrayList<>();
            for (HotMod hm : active.values()) {
                boolean live = hm.classification().unloadable();
                out.add(new ModStatus(hm.classification().jar().displayName(), hm.classification().jar().path(),
                        ModStatus.State.LOADED, hm.tier(),
                        live ? "Running. Can be switched off." : "Running until restart (adds game content).", live));
            }
            for (Classification c : pending.values()) {
                if (parked.containsKey(c.jar().path())) continue; // blocked by a problem, shown below
                out.add(new ModStatus(c.jar().displayName(), c.jar().path(), ModStatus.State.WAITING, c.tier(),
                        c.tier() == HotLoadTier.LIVE ? "Waiting for the game to finish loading." : "Loads when you return to the title screen.",
                        false));
            }
            out.addAll(parked.values());
            return List.copyOf(out);
        }, control);
    }

    /** Switches a LIVE hot-loaded mod off for the rest of this session (the jar stays in the folder). */
    public CompletableFuture<Boolean> requestUnload(Path jar) {
        return CompletableFuture.supplyAsync(() -> {
            HotMod hm = active.get(jar);
            if (hm == null || !hm.classification().unloadable()) return false;
            unload(hm);
            parked.put(jar, new ModStatus(hm.classification().jar().displayName(), jar, ModStatus.State.NEXT_LAUNCH,
                    hm.tier(), "Switched off for this session; loads again next launch.", false));
            return true;
        }, control);
    }

    public List<Classification> pendingJars() {
        return CompletableFuture.supplyAsync(() -> List.copyOf(pending.values()), control).join();
    }

    // ---------------------------------------------------------------- control thread only

    private void handleChanges(List<Change> changes) {
        List<CompletableFuture<Classification>> scans = new ArrayList<>();
        for (Change c : changes) {
            Path jar = c.jar();
            told.removeIf(s -> s.endsWith("|" + jar));
            parked.remove(jar);
            if (c.kind() == Kind.REMOVED) {
                pending.remove(jar);
                HotMod hm = active.get(jar);
                if (hm != null && hm.classification().unloadable()) {
                    unload(hm);
                } else if (hm != null) {
                    tellOnce(Notice.Level.INFO, jar, jar.getFileName() + " was removed; it stays loaded until you restart.");
                }
                continue;
            }
            scans.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return classifier.classify(scanner.scan(jar));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, workers));
        }
        for (int i = 0; i < scans.size(); i++) {
            try {
                Classification cls = scans.get(i).join();
                if (cls.jar().mods().isEmpty() && cls.tier() != HotLoadTier.RESTART) continue;
                pending.put(cls.jar().path(), cls);
            } catch (RuntimeException e) {
                bridge.notify(new Notice(Notice.Level.ERROR, "Could not read a new jar: " + rootMessage(e)));
            }
        }
        evaluate();
    }

    private void evaluate() {
        if (pending.isEmpty()) return;
        GameState state = bridge.state();
        LoadPlan plan = resolver.resolve(List.copyOf(pending.values()), bridge.loadedMods(), bridge.versionRules());
        pending.keySet().forEach(parked::remove); // problems are re-reported below if they still apply

        plan.problems().forEach((c, why) -> {
            tellOnce(Notice.Level.ERROR, c.jar().path(), "Can't load " + c.jar().displayName() + ": " + why);
            parked.put(c.jar().path(), new ModStatus(c.jar().displayName(), c.jar().path(), ModStatus.State.FAILED,
                    c.tier(), why, false));
        });

        for (Classification c : plan.order()) {
            HotLoadTier tier = plan.tierOf(c);
            Path jar = c.jar().path();
            if (tier == HotLoadTier.RESTART || tier.ordinal() > bridge.maxSupportedTier().ordinal()) {
                pending.remove(jar);
                String why = tier != HotLoadTier.RESTART ? "Kestrel can't load this kind of mod without a restart yet"
                        : c.reasons().isEmpty() ? "a dependency needs it" : c.reasons().get(0);
                tellOnce(Notice.Level.WARN, jar, c.jar().displayName() + " will load next time you start the game (" + why + ").");
                parked.put(jar, new ModStatus(c.jar().displayName(), jar, ModStatus.State.NEXT_LAUNCH, tier, why, false));
            } else if (!state.allows(tier)) {
                if (state != GameState.LOADING)
                    tellOnce(Notice.Level.INFO, jar, c.jar().displayName() + " will load when you return to the title screen.");
            } else {
                load(c, tier);
            }
        }
    }

    private void load(Classification c, HotLoadTier tier) {
        busy.set(true);
        Path jar = c.jar().path();
        HotModClassLoader cl = null;
        try {
            // Upgrading a live mod: switch the old copy off first.
            for (ModEntry m : c.jar().mods()) {
                HotMod old = findActive(m.modId());
                if (old != null) unload(old);
            }
            String label = c.jar().mods().get(0).modId();
            cl = HotModClassLoader.create(label, jar, c.jar().nestedJars(), nestedCacheDir, bridge.gameClassLoader());
            for (ModEntry m : c.jar().mods())
                for (DependencyInfo d : m.dependencies()) {
                    HotMod dep = findActive(d.modId());
                    if (dep != null) cl.addPeer(dep.classLoader());
                }
            HotModClassLoader loader = cl;
            HotModClassLoader.PreloadResult preload = CompletableFuture.supplyAsync(() -> {
                try {
                    return loader.preloadAll();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }, workers).join();

            HotMod hm = new HotMod(c, tier, cl, preload);
            runOnMainThread(bridge.activationSteps(hm));
            active.put(jar, hm);
            pending.remove(jar);
            parked.remove(jar);
            bridge.notify(new Notice(Notice.Level.INFO, "Loaded " + c.jar().displayName()
                    + (tier == HotLoadTier.LIVE ? " (live)" : " (from title screen)")));
        } catch (RuntimeException | IOException e) {
            pending.remove(jar);
            parked.put(jar, new ModStatus(c.jar().displayName(), jar, ModStatus.State.FAILED, tier,
                    "Error while loading: " + rootMessage(e), false));
            if (cl != null) closeQuietly(cl);
            bridge.notify(new Notice(Notice.Level.ERROR, "Failed to load " + c.jar().displayName() + ": " + rootMessage(e)));
        } finally {
            busy.set(false);
        }
    }

    private void unload(HotMod hm) {
        busy.set(true);
        try {
            runOnMainThread(bridge.deactivationSteps(hm));
        } catch (RuntimeException e) {
            bridge.notify(new Notice(Notice.Level.ERROR, "Error while unloading " + hm.primaryModId() + ": " + rootMessage(e)));
        } finally {
            active.remove(hm.classification().jar().path());
            WeakReference<ClassLoader> ref = hm.classLoader().weakRef();
            closeQuietly(hm.classLoader());
            busy.set(false);
            String id = hm.primaryModId();
            CompletableFuture.runAsync(() -> {
                if (!LeakCheck.collected(ref, 5))
                    bridge.notify(new Notice(Notice.Level.WARN,
                            id + " was switched off, but something still references its classes; that memory is freed on restart."));
            }, workers);
        }
        bridge.notify(new Notice(Notice.Level.INFO, "Unloaded " + hm.primaryModId()));
    }

    private void runOnMainThread(List<BudgetedTask> steps) {
        // Once a step fails the rest are skipped, so a half-built mod is not pushed further.
        AtomicBoolean failed = new AtomicBoolean();
        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (BudgetedTask step : steps) {
            futures.add(mainThread.submit(() -> {
                if (failed.get()) return true;
                try {
                    return step.step();
                } catch (Exception | Error e) {
                    failed.set(true);
                    throw e;
                }
            }));
        }
        for (CompletableFuture<Void> f : futures) f.join();
    }

    private HotMod findActive(String modId) {
        for (HotMod hm : active.values())
            for (ModEntry m : hm.classification().jar().mods())
                if (m.modId().equals(modId)) return hm;
        return null;
    }

    private void tellOnce(Notice.Level level, Path jar, String message) {
        if (told.add(message + "|" + jar)) bridge.notify(new Notice(level, message));
    }

    private static void closeQuietly(HotModClassLoader cl) {
        try {
            cl.close();
        } catch (IOException ignored) {
            // nothing useful to do
        }
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t.getMessage() != null ? t.getMessage() : t.toString();
    }

    @Override
    public void close() {
        control.shutdownNow();
    }
}
