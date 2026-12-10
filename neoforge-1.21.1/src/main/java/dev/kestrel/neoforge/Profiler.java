package dev.kestrel.neoforge;

import dev.kestrel.core.profile.CallTree;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.LayeredDraw;
import net.neoforged.bus.api.EventListener;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.gui.GuiLayerManager;
import net.neoforged.neoforge.common.NeoForge;

import java.nio.file.Path;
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
    /** Per-listener call tree of the last (or running) session, for the flamegraph. Game thread. */
    private static CallTree tree;
    private static Path lastReport;
    /** This session's report folder, created on the first export and reused after that. */
    private static Path runDir;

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

    private record TimedLayer(LayeredDraw.Layer inner, LongAdder meter, CallTree tree, String mod, String name) implements LayeredDraw.Layer {
        @Override
        public void render(net.minecraft.client.gui.GuiGraphics graphics, net.minecraft.client.DeltaTracker delta) {
            long start = System.nanoTime();
            tree.enter("HUD layer", mod, name);
            try {
                inner.render(graphics, delta);
            } finally {
                tree.exit();
                meter.add(System.nanoTime() - start);
            }
        }
    }

    /** Starts measuring every mod for {@code seconds}. Game thread. */
    static void measureAll(int seconds) {
        if (!measuringAll()) {
            CallTree t = new CallTree("client thread");
            BusTimer.detailedName = Profiler::stageName;
            Map<EventListener, EventListener> back = BusTimer.wrap(NeoForge.EVENT_BUS, Thread.currentThread(), mod -> BusTimer.Meter.of(meter(mod)), t);
            if (back == null) {
                KestrelMod.LOG.warn("Kestrel: the server profiler is running; try again when it has finished");
                return;
            }
            undo = back;
            tree = t;
            lastReport = null;
            runDir = null;
            sessionStart = totals();
            sessionStartNanos = System.nanoTime();
            sessionEnd = null;
            List<GuiLayerManager.NamedLayer> layers = NeoForgeBridge.guiLayers(Minecraft.getInstance());
            for (int i = 0; i < layers.size(); i++) {
                var named = layers.get(i);
                if (named.layer().getClass().getName().startsWith("dev.kestrel.")) continue; // hot mods: already timed
                layers.set(i, new GuiLayerManager.NamedLayer(named.name(),
                        new TimedLayer(named.layer(), meter(named.name().getNamespace()), t, named.name().getNamespace(), named.name().toString())));
            }
            KestrelMod.LOG.info("Kestrel: measuring {} listeners and the HUD for {} s", back.size(), seconds);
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
            BusTimer.unwrap(NeoForge.EVENT_BUS, undo);
            List<GuiLayerManager.NamedLayer> layers = NeoForgeBridge.guiLayers(Minecraft.getInstance());
            for (int i = 0; i < layers.size(); i++)
                if (layers.get(i).layer() instanceof TimedLayer t)
                    layers.set(i, new GuiLayerManager.NamedLayer(layers.get(i).name(), t.inner()));
        } finally {
            undo = Map.of();
        }
        export();
    }

    private static final Map<Object, String> STAGE_NAMES = new java.util.IdentityHashMap<>();

    /** Level rendering fires once per stage (about 11 times a frame): show which stage. */
    private static String stageName(net.neoforged.bus.api.Event event) {
        if (!(event instanceof net.neoforged.neoforge.client.event.RenderLevelStageEvent e)) return null;
        return STAGE_NAMES.computeIfAbsent(e.getStage(), st -> {
            String n = String.valueOf(st);
            return "RenderLevelStageEvent[" + n.substring(n.indexOf(':') + 1) + "]";
        });
    }

    static CallTree tree() {
        return tree;
    }

    static Path lastReport() {
        return lastReport;
    }

    /** Writes the flamegraph page and text files for the last (or running) session. Game thread. */
    static Path export() {
        if (tree == null) return null;
        if (runDir == null) {
            try {
                runDir = ReportDirs.newRun("client listeners");
            } catch (java.io.IOException e) {
                KestrelMod.LOG.warn("Kestrel: couldn't create the report folder", e);
                return null;
            }
        }
        Path p = ListenerReports.write(runDir, tree, sessionNanos() / 1e9, "client");
        if (p != null) {
            lastReport = p;
            KestrelMod.LOG.info("Kestrel: listener profile written to {}", p);
        }
        return p;
    }

    static long sessionNanos() {
        if (sessionStart == null) return 0;
        return (sessionEnd != null ? sessionEndNanos : System.nanoTime()) - sessionStartNanos;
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



}
