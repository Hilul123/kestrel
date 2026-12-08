package dev.kestrel.neoforge;

import dev.kestrel.core.assets.QuickReload;
import dev.kestrel.core.classify.HotLoadTier;
import dev.kestrel.core.deps.LoadedMod;
import dev.kestrel.core.deps.VersionRules;
import dev.kestrel.core.metadata.EntryClass;
import dev.kestrel.core.metadata.ModEntry;
import dev.kestrel.core.metadata.ModJarInfo;
import dev.kestrel.core.pipeline.GameBridge;
import dev.kestrel.core.pipeline.GameState;
import dev.kestrel.core.pipeline.HotMod;
import dev.kestrel.core.pipeline.Notice;
import dev.kestrel.core.sched.BudgetedTask;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.DeferredWorkQueue;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.ModLoadingContext;
import net.neoforged.fml.config.ConfigTracker;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLConstructModEvent;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.fml.event.lifecycle.ParallelDispatchEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.GuiLayerManager;
import net.neoforged.neoforge.common.NeoForge;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

/**
 * Milestone 2 bridge: switches LIVE-tier (client-only, no registries) mods on and off in a
 * running NeoForge 1.21.1 client. Everything here runs on the game thread unless noted.
 */
final class NeoForgeBridge implements GameBridge {

    /** What Kestrel changed in the game for one hot mod, so it can be undone. */
    private static final class Footprint {
        final List<HotModContainer> containers = new ArrayList<>();
        final List<KeyMapping> keyMappings = new ArrayList<>();
        final Set<Object> guiLayerNames = new HashSet<>();
        final List<PreparableReloadListener> reloadListeners = new ArrayList<>();
        boolean hasPack;
        /** Namespaces mounted without a full reload, or null if the pack went in through a full reload. */
        Set<String> quickNamespaces;
        boolean registeredContent;
        ListenerGuard.Fuse fuse;
    }

    private final Map<HotMod, Footprint> footprints = new IdentityHashMap<>();
    private final Map<String, LoadedMod> loaded = new ConcurrentHashMap<>();
    private volatile GameState state = GameState.LOADING;
    private final VersionRules versionRules;

    NeoForgeBridge() {
        ModList.get().forEachModContainer((id, c) ->
                loaded.put(id, LoadedMod.atStartup(id, c.getModInfo().getVersion().toString())));
        versionRules = readVersionRules();
    }

    @Override
    public VersionRules versionRules() {
        return versionRules;
    }

    /** FML's VersionSupportMatrix (1.21 mods on 1.21.1) and fml.toml dependency overrides. */
    private static VersionRules readVersionRules() {
        Map<String, List<String>> also = new HashMap<>();
        try {
            Map<String, List<?>> matrix = Reflect.get(net.neoforged.fml.loading.VersionSupportMatrix.class, null, "overrideVersions");
            matrix.forEach((key, versions) -> {
                if (key.startsWith("mod."))
                    also.put(key.substring(4), versions.stream().map(Object::toString).toList());
            });
        } catch (RuntimeException e) {
            KestrelMod.LOG.warn("Kestrel: couldn't read FML's version support matrix", e);
        }
        Map<String, Set<String>> softened = new HashMap<>();
        net.neoforged.fml.loading.FMLConfig.getDependencyOverrides().forEach((modId, overrides) -> {
            for (var o : overrides) if (o.remove()) softened.computeIfAbsent(modId, k -> new HashSet<>()).add(o.modId());
        });
        return new VersionRules(Map.copyOf(also), Map.copyOf(softened));
    }

    // ------------------------------------------------------------------ GameBridge

    @Override
    public GameState state() {
        return state;
    }

    /** Called every client tick on the game thread. */
    GameState refreshState() {
        Minecraft mc = Minecraft.getInstance();
        GameState s;
        if (mc.getOverlay() != null) s = GameState.LOADING;
        else if (mc.level != null) s = mc.hasSingleplayerServer() ? GameState.IN_WORLD : GameState.ON_SERVER;
        else if (mc.getConnection() != null || mc.getSingleplayerServer() != null || mc.screen instanceof ConnectScreen)
            s = GameState.LOADING; // joining or leaving a world
        else s = GameState.MAIN_MENU;
        state = s;
        return s;
    }

    @Override
    public Map<String, LoadedMod> loadedMods() {
        return Map.copyOf(loaded);
    }

    @Override
    public ClassLoader gameClassLoader() {
        return KestrelMod.class.getClassLoader();
    }

    @Override
    public HotLoadTier maxSupportedTier() {
        return HotLoadTier.MAIN_MENU;
    }

    @Override
    public void notify(Notice notice) {
        switch (notice.level()) {
            case ERROR -> KestrelMod.LOG.error("Kestrel: {}", notice.message());
            case WARN -> KestrelMod.LOG.warn("Kestrel: {}", notice.message());
            default -> KestrelMod.LOG.info("Kestrel: {}", notice.message());
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> SystemToast.addOrUpdate(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                Component.literal("Kestrel"), Component.literal(notice.message())));
    }

    // ------------------------------------------------------------------ switching on

    @Override
    public List<BudgetedTask> activationSteps(HotMod mod) {
        Footprint fp = new Footprint();
        ModJarInfo jar = mod.classification().jar();
        List<BudgetedTask> steps = new ArrayList<>();
        // Everything from construction to "load complete" runs in ONE tick. Mods expect their
        // configs to be loaded and setup to have run before any game event reaches them, and a
        // render frame between these steps would deliver events to a half-initialised mod.
        // The expensive part (reading and defining classes) already happened on a worker.
        boolean content = mod.tier() == HotLoadTier.MAIN_MENU;
        steps.add(BudgetedTask.once(() -> {
            if (content) requireTitleScreen();
            footprints.put(mod, fp);
            try {
                for (ModEntry entry : jar.mods()) fp.containers.add(createContainer(mod, entry));
                for (HotModContainer c : fp.containers) construct(mod, c);
                for (HotModContainer c : fp.containers) {
                    loadConfigs(c);
                    addToModList(c);
                }
                if (content) {
                    fp.registeredContent = true;
                    ContentLoader.registerContent(fp.containers);
                }
                for (HotModContainer c : fp.containers) {
                    lifecycle(c, FMLCommonSetupEvent::new);
                    lifecycle(c, FMLClientSetupEvent::new);
                }
                for (HotModContainer c : fp.containers) registerClientThings(c, fp);
                for (HotModContainer c : fp.containers) lifecycle(c, FMLLoadCompleteEvent::new);
            } catch (Exception | LinkageError e) {
                // Leave nothing of the failed mod behind in the running game.
                undo(mod, fp);
                footprints.remove(mod);
                if (fp.registeredContent)
                    throw new IllegalStateException(e.getMessage() + " (some of its blocks/items may already be registered; restart the game before playing)", e);
                throw e;
            }
            for (ModEntry entry : jar.mods())
                loaded.put(entry.modId(), new LoadedMod(entry.modId(), entry.version(), true, mod.tier()));
            try {
                installGuards(mod, fp);
            } catch (RuntimeException e) {
                KestrelMod.LOG.warn("Kestrel: crash guard unavailable for {}; errors in it will crash the game", mod.primaryModId(), e);
            }
        }));
        if (jar.hasAssets() || jar.hasDataFiles() || content) {
            steps.add(BudgetedTask.once(() -> {
                HotPacks.add(jar.mods().get(0).modId(), jar.displayName(), jar.path());
                fp.hasPack = true;
            }));
            Optional<String> whyFull = content ? Optional.of("it adds game content") : QuickReload.whyFullReload(jar);
            steps.add(new BudgetedTask() {
                BudgetedTask inner;
                long started;

                @Override
                public boolean step() throws Exception {
                    if (inner == null) {
                        started = System.nanoTime();
                        inner = whyFull.isEmpty() ? tryQuickAssets(mod, fp) : null;
                        if (inner == null) {
                            KestrelMod.LOG.info("Kestrel: full resource reload for {} ({})", jar.displayName(),
                                    whyFull.orElse(fp.reloadListeners.isEmpty() ? "its asset namespace is already in use" : "it adds reload listeners"));
                            inner = reloadResources();
                        }
                    }
                    if (!inner.step()) return false;
                    KestrelMod.LOG.info("Kestrel: assets of {} ready after {} ms", jar.displayName(), (System.nanoTime() - started) / 1_000_000);
                    return true;
                }
            });
        } else {
            // New reload listeners only run on a reload, so do one if the mod added any.
            steps.add(new BudgetedTask() {
                BudgetedTask inner;

                @Override
                public boolean step() throws Exception {
                    if (fp.reloadListeners.isEmpty()) return true;
                    if (inner == null) inner = reloadResources();
                    return inner.step();
                }
            });
        }
        return steps;
    }

    private HotModContainer createContainer(HotMod mod, ModEntry entry) throws ClassNotFoundException {
        HotModContainer c = new HotModContainer(entry);
        boolean single = mod.classification().jar().mods().size() == 1;
        for (EntryClass ec : mod.classification().jar().bytecode().entrypoints()) {
            boolean mine = entry.modId().equals(ec.modId()) || (ec.modId() == null && single);
            if (mine && ec.appliesTo(dist())) c.modClasses.add(Class.forName(ec.className(), true, mod.classLoader()));
        }
        return c;
    }

    private void construct(HotMod mod, HotModContainer c) throws Exception {
        ModLoadingContext ctx = ModLoadingContext.get();
        ctx.setActiveContainer(c);
        try {
            for (Class<?> cls : c.modClasses) {
                Constructor<?>[] ctors = cls.getConstructors();
                if (ctors.length != 1)
                    throw new IllegalStateException(cls + " must have exactly one public constructor");
                Map<Class<?>, Object> injectable = Map.of(IEventBus.class, c.getEventBus(), ModContainer.class, c,
                        Dist.class, FMLEnvironment.dist);
                Class<?>[] types = ctors[0].getParameterTypes();
                Object[] args = new Object[types.length];
                for (int i = 0; i < types.length; i++) {
                    args[i] = injectable.get(types[i]);
                    if (args[i] == null) throw new IllegalStateException(cls + " asks for unsupported " + types[i]);
                }
                try {
                    ctors[0].newInstance(args);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof Exception ex) throw ex;
                    if (cause instanceof Error err) throw err;
                    throw e;
                }
            }
            registerSubscribers(mod, c);
            lifecycle(c, FMLConstructModEvent::new);
        } finally {
            ctx.setActiveContainer(null);
        }
    }

    /** Same rules as FML's AutomaticEventSubscriber. */
    private void registerSubscribers(HotMod mod, HotModContainer c) throws ClassNotFoundException {
        boolean single = mod.classification().jar().mods().size() == 1;
        for (EntryClass ec : mod.classification().jar().bytecode().eventSubscribers()) {
            boolean mine = c.getModId().equals(ec.modId()) || (ec.modId() == null && single);
            if (!mine || !ec.appliesTo(dist())) continue;
            Class<?> cls = Class.forName(ec.className(), true, mod.classLoader());
            List<Method> modBus = new ArrayList<>();
            List<Method> gameBus = new ArrayList<>();
            for (Method m : cls.getDeclaredMethods()) {
                if (!m.isAnnotationPresent(SubscribeEvent.class) || !Modifier.isStatic(m.getModifiers())) continue;
                if (m.getParameterCount() != 1 || !Event.class.isAssignableFrom(m.getParameterTypes()[0])) continue;
                (IModBusEvent.class.isAssignableFrom(m.getParameterTypes()[0]) ? modBus : gameBus).add(m);
            }
            if (modBus.isEmpty()) NeoForge.EVENT_BUS.register(cls);
            else if (gameBus.isEmpty()) c.getEventBus().register(cls);
            else {
                for (Method m : modBus) c.getEventBus().register(m);
                for (Method m : gameBus) NeoForge.EVENT_BUS.register(m);
            }
        }
    }

    /** Posts one lifecycle event to one mod and runs the work it queued, like FML does at startup. */
    private static void lifecycle(HotModContainer c, BiFunction<ModContainer, DeferredWorkQueue, ParallelDispatchEvent> ctor) {
        DeferredWorkQueue queue = new DeferredWorkQueue("kestrel:" + c.getModId());
        ModLoadingContext.get().setActiveContainer(c);
        try {
            postTo(c, ctor.apply(c, queue));
        } finally {
            ModLoadingContext.get().setActiveContainer(null);
        }
        queue.runTasks();
    }

    @SuppressWarnings("unchecked")
    static <T extends Event & IModBusEvent> void postTo(ModContainer c, Event e) {
        c.acceptEvent((T) e);
    }

    private void registerClientThings(HotModContainer c, Footprint fp) {
        Minecraft mc = Minecraft.getInstance();

        // Key mappings: register, then re-read options.txt so saved bindings apply.
        Set<KeyMapping> before = new HashSet<>(Arrays.asList(mc.options.keyMappings));
        postTo(c, new RegisterKeyMappingsEvent(mc.options));
        for (KeyMapping k : mc.options.keyMappings) if (!before.contains(k)) fp.keyMappings.add(k);
        if (!fp.keyMappings.isEmpty()) {
            mc.options.load();
            KeyMapping.resetMapping();
        }

        // HUD layers.
        List<GuiLayerManager.NamedLayer> layers = guiLayers(mc);
        Set<Object> names = new HashSet<>();
        for (var l : layers) names.add(l.name());
        postTo(c, new RegisterGuiLayersEvent(layers));
        for (var l : layers) if (!names.contains(l.name())) fp.guiLayerNames.add(l.name());

        // Resource reload listeners (used on the next reload).
        ReloadableResourceManager rm = (ReloadableResourceManager) mc.getResourceManager();
        List<PreparableReloadListener> listeners = Reflect.get(ReloadableResourceManager.class, rm, "listeners");
        int count = listeners.size();
        postTo(c, new RegisterClientReloadListenersEvent(rm));
        fp.reloadListeners.addAll(listeners.subList(count, listeners.size()));
    }

    private static void addToModList(HotModContainer c) {
        ModList ml = ModList.get();
        Map<String, ModContainer> indexed = Reflect.get(ModList.class, ml, "indexedMods");
        indexed.put(c.getModId(), c);
        List<ModContainer> mods = new ArrayList<>(Reflect.<List<ModContainer>>get(ModList.class, ml, "mods"));
        mods.add(c);
        Reflect.set(ModList.class, ml, "mods", mods);
        List<ModContainer> sorted = new ArrayList<>(Reflect.<List<ModContainer>>get(ModList.class, ml, "sortedContainers"));
        sorted.add(c);
        Reflect.set(ModList.class, ml, "sortedContainers", List.copyOf(sorted));
    }

    /** Configs are normally opened during startup; open the hot mod's client and common ones now. */
    private static void loadConfigs(HotModContainer c) {
        Map<String, List<ModConfig>> byMod = Reflect.get(ConfigTracker.class, ConfigTracker.INSTANCE, "configsByMod");
        List<ModConfig> configs = byMod.getOrDefault(c.getModId(), List.of());
        for (ModConfig config : List.copyOf(configs)) {
            if (config.getType() == ModConfig.Type.CLIENT || config.getType() == ModConfig.Type.COMMON) {
                Reflect.call(ConfigTracker.class, null, "openConfig",
                        new Class<?>[] { ModConfig.class, Path.class, Path.class },
                        config, FMLPaths.CONFIGDIR.get(), null);
            }
        }
    }

    // ------------------------------------------------------------------ switching off

    @Override
    public List<BudgetedTask> deactivationSteps(HotMod mod) {
        List<BudgetedTask> steps = new ArrayList<>();
        steps.add(BudgetedTask.once(() -> {
            Footprint fp = footprints.get(mod);
            if (fp != null) undo(mod, fp);
        }));
        steps.add(new BudgetedTask() {
            BudgetedTask reload;

            @Override
            public boolean step() throws Exception {
                Footprint fp = footprints.get(mod);
                if (fp == null || !fp.hasPack) return finish();
                if (reload == null) {
                    String modId = mod.classification().jar().mods().get(0).modId();
                    if (fp.quickNamespaces != null) {
                        QuickAssets.unmount(modId, fp.quickNamespaces);
                        HotPacks.remove(modId);
                        Minecraft.getInstance().getResourcePackRepository().reload();
                        reload = QuickAssets.rebuildLanguage();
                    } else {
                        HotPacks.remove(modId);
                        reload = reloadResources();
                    }
                }
                return reload.step() && finish();
            }

            private boolean finish() {
                footprints.remove(mod);
                for (ModEntry e : mod.classification().jar().mods()) loaded.remove(e.modId());
                return true;
            }
        });
        return steps;
    }

    /** Content can only be registered with no world open; the state may have changed since the check. */
    private static void requireTitleScreen() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null || mc.getSingleplayerServer() != null || mc.getConnection() != null)
            throw new IllegalStateException("a world was opened before loading finished; it will load next time you're at the title screen");
    }

    // ------------------------------------------------------------------ crash guard

    /**
     * From here on, an exception in one of the mod's game-bus listeners or HUD layers switches
     * the mod's listeners off and shows a toast, instead of crashing the game.
     */
    private void installGuards(HotMod mod, Footprint fp) {
        String id = mod.primaryModId();
        fp.fuse = new ListenerGuard.Fuse(id, t -> {
            KestrelMod.LOG.error("Kestrel: hot-loaded mod {} threw an error; its event listeners are now off", id, t);
            notify(new Notice(Notice.Level.ERROR, mod.classification().jar().displayName()
                    + " hit an error and was paused. Remove and re-add the jar to retry. Details in latest.log."));
        });
        ListenerGuard.guard(NeoForge.EVENT_BUS, mod.classLoader(), fp.fuse);
        List<GuiLayerManager.NamedLayer> layers = guiLayers(Minecraft.getInstance());
        for (int i = 0; i < layers.size(); i++) {
            var named = layers.get(i);
            if (!fp.guiLayerNames.contains(named.name())) continue;
            var inner = named.layer();
            ListenerGuard.Fuse fuse = fp.fuse;
            layers.set(i, new GuiLayerManager.NamedLayer(named.name(), (graphics, delta) -> {
                if (fuse.blown) return;
                long start = System.nanoTime();
                try {
                    inner.render(graphics, delta);
                } catch (Throwable t) {
                    fuse.blow(t);
                } finally {
                    fuse.nanos.add(System.nanoTime() - start);
                }
            }));
        }
    }

    /** Mods can add listeners later (e.g. when joining a world); guard those too. Game thread. */
    void refreshGuards() {
        footprints.forEach((mod, fp) -> {
            if (fp.fuse != null) ListenerGuard.guard(NeoForge.EVENT_BUS, mod.classLoader(), fp.fuse);
        });
    }

    /** Reverses everything a (possibly half-finished) activation did, except the resource pack. */
    private void undo(HotMod mod, Footprint fp) {
        unregisterGameListeners(mod.classLoader());
        Minecraft mc = Minecraft.getInstance();
        if (!fp.keyMappings.isEmpty()) {
            Set<KeyMapping> gone = new HashSet<>(fp.keyMappings);
            mc.options.keyMappings = Arrays.stream(mc.options.keyMappings).filter(k -> !gone.contains(k))
                    .toArray(KeyMapping[]::new);
            Map<String, KeyMapping> all = Reflect.get(KeyMapping.class, null, "ALL");
            all.values().removeIf(gone::contains);
            KeyMapping.resetMapping();
        }
        guiLayers(mc).removeIf(l -> fp.guiLayerNames.contains(l.name()));
        List<PreparableReloadListener> listeners = Reflect.get(ReloadableResourceManager.class,
                mc.getResourceManager(), "listeners");
        listeners.removeAll(fp.reloadListeners);
        for (HotModContainer c : fp.containers) {
            removeFromModList(c);
            unloadConfigs(c);
        }
    }

    /** Removes every game-bus listener whose code lives in the hot mod's class loader. */
    private static void unregisterGameListeners(ClassLoader hot) {
        Map<Object, ?> listeners = Reflect.getByType(NeoForge.EVENT_BUS.getClass(), NeoForge.EVENT_BUS, ConcurrentHashMap.class);
        for (Object key : List.copyOf(listeners.keySet())) {
            ClassLoader owner = key instanceof Class<?> c ? c.getClassLoader()
                    : key instanceof Method m ? m.getDeclaringClass().getClassLoader()
                    : key.getClass().getClassLoader();
            if (owner == hot) NeoForge.EVENT_BUS.unregister(key);
        }
    }

    private static void removeFromModList(HotModContainer c) {
        ModList ml = ModList.get();
        Map<String, ModContainer> indexed = Reflect.get(ModList.class, ml, "indexedMods");
        indexed.remove(c.getModId(), c);
        List<ModContainer> mods = new ArrayList<>(Reflect.<List<ModContainer>>get(ModList.class, ml, "mods"));
        mods.remove(c);
        Reflect.set(ModList.class, ml, "mods", mods);
        List<ModContainer> sorted = new ArrayList<>(Reflect.<List<ModContainer>>get(ModList.class, ml, "sortedContainers"));
        sorted.remove(c);
        Reflect.set(ModList.class, ml, "sortedContainers", List.copyOf(sorted));
    }

    private static void unloadConfigs(HotModContainer c) {
        ConfigTracker t = ConfigTracker.INSTANCE;
        Map<String, List<ModConfig>> byMod = Reflect.get(ConfigTracker.class, t, "configsByMod");
        List<ModConfig> configs = byMod.remove(c.getModId());
        if (configs == null) return;
        Map<String, ModConfig> fileMap = Reflect.get(ConfigTracker.class, t, "fileMap");
        Map<ModConfig.Type, Set<ModConfig>> sets = Reflect.get(ConfigTracker.class, t, "configSets");
        for (ModConfig config : configs) {
            fileMap.remove(config.getFileName(), config);
            sets.values().forEach(s -> s.remove(config));
            try {
                Reflect.call(ConfigTracker.class, null, "unloadConfig", new Class<?>[] { ModConfig.class }, config);
            } catch (IllegalStateException e) {
                KestrelMod.LOG.warn("Kestrel: couldn't close config {} of {}", config.getFileName(), c.getModId(), e);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    static List<GuiLayerManager.NamedLayer> guiLayers(Minecraft mc) {
        GuiLayerManager manager = Reflect.get(net.minecraft.client.gui.Gui.class, mc.gui, "layerManager");
        return Reflect.get(GuiLayerManager.class, manager, "layers");
    }

    /**
     * Mounts a small mod's assets without a full reload. Returns the remaining work (a language
     * rebuild), or null if the quick path doesn't apply and a full reload is needed.
     */
    private static BudgetedTask tryQuickAssets(HotMod mod, Footprint fp) {
        if (!fp.reloadListeners.isEmpty()) return null;
        ModJarInfo jar = mod.classification().jar();
        Set<String> namespaces = QuickReload.namespaces(jar);
        String modId = jar.mods().get(0).modId();
        try {
            if (!QuickAssets.mount(modId, jar.displayName(), namespaces)) return null;
        } catch (RuntimeException | LinkageError e) {
            KestrelMod.LOG.warn("Kestrel: quick asset load unavailable, using a full reload", e);
            return null;
        }
        fp.quickNamespaces = namespaces;
        // Keep the pack list in step so a later full reload (F3+T, options) still includes the mod.
        Minecraft.getInstance().getResourcePackRepository().reload();
        KestrelMod.LOG.info("Kestrel: mounted assets of {} without a full reload ({})", jar.displayName(), jar.assetDirs());
        return QuickAssets.rebuildLanguage();
    }

    /** Starts a resource reload and finishes once it completes; it runs across many ticks. */
    private static BudgetedTask reloadResources() {
        return new BudgetedTask() {
            CompletableFuture<Void> running;

            @Override
            public boolean step() {
                if (running == null) {
                    Minecraft mc = Minecraft.getInstance();
                    mc.getResourcePackRepository().reload();
                    running = mc.reloadResourcePacks();
                }
                if (!running.isDone()) return false;
                running.join();
                return true;
            }
        };
    }

    private static String dist() {
        return FMLEnvironment.dist == Dist.CLIENT ? "CLIENT" : "DEDICATED_SERVER";
    }
}
