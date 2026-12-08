package dev.kestrel.neoforge;

import dev.kestrel.core.load.HotModClassLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.LayeredDraw;
import net.neoforged.bus.api.EventListener;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.gui.GuiLayerManager;
import net.neoforged.neoforge.common.NeoForge;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Per-mod game-thread time, counted in game-bus event listeners and HUD layers. Hot-loaded mods
 * are always measured (their crash guard does it). Startup mods are measured only during a
 * timed session started from the Kestrel screen; their listeners are wrapped for that session
 * and put back afterwards, so there is no cost when nobody is looking.
 * <p>
 * Not counted: mixin code, block entity and entity ticking, rendering outside HUD layers.
 */
final class Profiler {
    private Profiler() {}

    private static final Map<String, LongAdder> METERS = new ConcurrentHashMap<>();

    private static Map<EventListener, EventListener> undo = Map.of();
    /** Totals when the last "measure all" session started and ended (end null while running). */
    private static Map<String, Long> sessionStart;
    private static Map<String, Long> sessionEnd;
    private static long sessionStartNanos;
    private static long sessionEndNanos;
    private static long endsAtTick = -1;
    private static long ticks;

    static LongAdder meter(String modId) {
        return METERS.computeIfAbsent(modId, k -> new LongAdder());
    }

    static Map<String, Long> totals() {
        Map<String, Long> out = new HashMap<>();
        METERS.forEach((k, v) -> out.put(k, v.sum()));
        return out;
    }

    static boolean measuringAll() {
        return endsAtTick >= 0;
    }

    static int secondsLeft() {
        return measuringAll() ? (int) Math.max(0, (endsAtTick - ticks + 19) / 20) : 0;
    }

    private static WrappingListener.Body timed(LongAdder meter) {
        return (inner, event) -> {
            long start = System.nanoTime();
            try {
                inner.invoke(event);
            } finally {
                meter.add(System.nanoTime() - start);
            }
        };
    }

    private record TimedLayer(LayeredDraw.Layer inner, LongAdder meter) implements LayeredDraw.Layer {
        @Override
        public void render(net.minecraft.client.gui.GuiGraphics graphics, net.minecraft.client.DeltaTracker delta) {
            long start = System.nanoTime();
            try {
                inner.render(graphics, delta);
            } finally {
                meter.add(System.nanoTime() - start);
            }
        }
    }

    /** Starts measuring every mod for {@code seconds}. Game thread. */
    static void measureAll(int seconds) {
        if (!measuringAll()) {
            sessionStart = totals();
            sessionStartNanos = System.nanoTime();
            sessionEnd = null;
            Map<String, String> moduleToMod = moduleToMod();
            Map<EventListener, EventListener> swaps = ListenerGuard.replace(NeoForge.EVENT_BUS, (owner, l) -> {
                if (ListenerGuard.isGuard(l)) return null;
                Class<?> c = ownerClass(owner);
                if (c.getClassLoader() instanceof HotModClassLoader) return null;
                String id = modOf(c, moduleToMod);
                if (id == null || id.equals(KestrelMod.MODID)) return null;
                return WrappingListener.wrap(l, timed(meter(id)));
            });
            Map<EventListener, EventListener> back = new java.util.IdentityHashMap<>();
            swaps.forEach((original, timed) -> back.put(timed, original));
            undo = back;
            List<GuiLayerManager.NamedLayer> layers = NeoForgeBridge.guiLayers(Minecraft.getInstance());
            for (int i = 0; i < layers.size(); i++) {
                var named = layers.get(i);
                if (named.layer().getClass().getName().startsWith("dev.kestrel.")) continue; // hot mods: already timed
                layers.set(i, new GuiLayerManager.NamedLayer(named.name(),
                        new TimedLayer(named.layer(), meter(named.name().getNamespace()))));
            }
            KestrelMod.LOG.info("Kestrel: measuring {} listeners and the HUD for {} s", swaps.size(), seconds);
        }
        endsAtTick = ticks + seconds * 20L;
    }

    /** Called every client tick. */
    static void tick() {
        ticks++;
        if (measuringAll() && ticks >= endsAtTick) stop();
    }

    static void stop() {
        if (!measuringAll()) return;
        endsAtTick = -1;
        sessionEnd = totals();
        sessionEndNanos = System.nanoTime();
        try {
            ListenerGuard.swap(NeoForge.EVENT_BUS, undo);
            List<GuiLayerManager.NamedLayer> layers = NeoForgeBridge.guiLayers(Minecraft.getInstance());
            for (int i = 0; i < layers.size(); i++)
                if (layers.get(i).layer() instanceof TimedLayer t)
                    layers.set(i, new GuiLayerManager.NamedLayer(layers.get(i).name(), t.inner()));
        } finally {
            undo = Map.of();
        }
    }

    static boolean hasSession() {
        return sessionStart != null;
    }

    static int sessionSeconds() {
        if (sessionStart == null) return 0;
        long end = sessionEnd != null ? sessionEndNanos : System.nanoTime();
        return (int) ((end - sessionStartNanos) / 1_000_000_000L);
    }

    /** Average ms per second for each mod over the last (or running) "measure all" session, highest first. */
    static List<Map.Entry<String, Double>> sessionAverages() {
        if (sessionStart == null) return List.of();
        Map<String, Long> end = sessionEnd != null ? sessionEnd : totals();
        long endNanos = sessionEnd != null ? sessionEndNanos : System.nanoTime();
        double seconds = Math.max(1e-3, (endNanos - sessionStartNanos) / 1e9);
        List<Map.Entry<String, Double>> out = new java.util.ArrayList<>();
        end.forEach((k, v) -> {
            double ms = (v - sessionStart.getOrDefault(k, 0L)) / 1e6 / seconds;
            if (ms > 0) out.add(Map.entry(k, ms));
        });
        out.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        return out;
    }

    static String displayName(String modId) {
        return ModList.get().getModContainerById(modId).map(c -> c.getModInfo().getDisplayName()).orElse(modId);
    }

    private static Class<?> ownerClass(Object owner) {
        if (owner instanceof Class<?> c) return c;
        if (owner instanceof Method m) return m.getDeclaringClass();
        return owner.getClass();
    }

    private static String modOf(Class<?> c, Map<String, String> moduleToMod) {
        Module module = c.getModule();
        if (!module.isNamed()) return null;
        return moduleToMod.getOrDefault(module.getName(), module.getName());
    }

    /** Module name of each mod file to its first mod id. */
    private static Map<String, String> moduleToMod() {
        Map<String, String> out = new HashMap<>();
        for (var file : ModList.get().getModFiles()) {
            try {
                if (file.getMods().isEmpty()) continue;
                out.put(file.getFile().getSecureJar().name(), file.getMods().get(0).getModId());
            } catch (RuntimeException ignored) {
                // a mod file without a jar; its listeners show under the module name
            }
        }
        return out;
    }
}
