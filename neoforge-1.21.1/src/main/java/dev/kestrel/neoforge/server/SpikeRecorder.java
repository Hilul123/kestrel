package dev.kestrel.neoforge.server;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.kestrel.neoforge.KestrelCommon;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Lag spike recorder. Normal ticks cost two volatile writes. A small watcher thread wakes every few ms;
 * only while a tick has already run longer than half the spike threshold does it take stack samples
 * of the server thread. When that tick ends over the threshold, the samples are kept as a spike.
 * {@code /kestrel spikes} shows the last spikes, {@code /kestrel spikes report} writes them all to a file.
 */
public final class SpikeRecorder {
    private SpikeRecorder() {}

    private static final int KEEP = 40, KEEP_WORST = 10, MAX_SAMPLES = 60;

    // written by the server thread, read by the watcher
    private static volatile long tickStart; // 0 = between ticks
    private static volatile long tickId;
    private static volatile Thread serverThread;

    // samples of the current tick (watcher writes, server thread takes at tick end)
    private static final Object LOCK = new Object();
    private static long samplesTick = -1;
    private static List<StackTraceElement[]> samples = new ArrayList<>();
    private static int stride = 1, seen;

    private static long gcAtStart;
    private static final Deque<Spike> SPIKES = new ArrayDeque<>();
    /** The worst spikes since the last clear, so a rare big one isn't pushed out by many small ones. */
    private static final List<Spike> WORST = new ArrayList<>();
    private static long spikeCount, normalTicks;
    private static double worstMs;
    private static String since = "";
    private static Thread watcher;
    private static volatile boolean running;
    static volatile int thresholdMs = 50, sampleMs = 2;
    static volatile boolean enabled = true;

    record Spike(String time, double ms, long gcMs, List<StackTraceElement[]> samples) {}

    public static void register(IEventBus gameBus) {
        gameBus.addListener(RegisterCommandsEvent.class, e -> registerCommand(e.getDispatcher()));
        gameBus.addListener(ServerStartedEvent.class, e -> start());
        gameBus.addListener(ServerStoppedEvent.class, e -> stopWatcher());
        gameBus.addListener(ServerTickEvent.Pre.class, e -> onTickStart());
        gameBus.addListener(ServerTickEvent.Post.class, e -> onTickEnd());
    }

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.on(KestrelConfig.SPIKES);
            thresholdMs = KestrelConfig.SPIKE_MS.get();
            sampleMs = KestrelConfig.SPIKE_SAMPLE_MS.get();
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }

    private static synchronized void start() {
        reloadConfig();
        synchronized (SPIKES) {
            SPIKES.clear();
            WORST.clear();
            spikeCount = normalTicks = 0;
            worstMs = 0;
            since = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
        }
        if (running) return;
        running = true;
        watcher = new Thread(SpikeRecorder::watch, "Kestrel spike watcher");
        watcher.setDaemon(true);
        watcher.setPriority(Thread.MAX_PRIORITY);
        watcher.start();
    }

    private static synchronized void stopWatcher() {
        running = false;
        if (watcher != null) watcher.interrupt();
        watcher = null;
        tickStart = 0;
    }

    private static void onTickStart() {
        if (!enabled) return;
        serverThread = Thread.currentThread();
        gcAtStart = ServerProfiler.gcTotals()[1];
        tickId++;
        tickStart = System.nanoTime();
    }

    private static void onTickEnd() {
        long start = tickStart;
        tickStart = 0;
        if (!enabled || start == 0) return;
        double ms = (System.nanoTime() - start) / 1e6;
        List<StackTraceElement[]> taken = null;
        synchronized (LOCK) {
            if (samplesTick == tickId && !samples.isEmpty()) {
                taken = samples;
                samples = new ArrayList<>();
            }
            samplesTick = -1;
        }
        if (ms < thresholdMs) {
            normalTicks++;
            return;
        }
        long gc = ServerProfiler.gcTotals()[1] - gcAtStart;
        synchronized (SPIKES) {
            spikeCount++;
            worstMs = Math.max(worstMs, ms);
            Spike spike = new Spike(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")), ms, gc,
                    taken == null ? List.of() : taken);
            SPIKES.addLast(spike);
            while (SPIKES.size() > KEEP) SPIKES.removeFirst();
            if (WORST.size() < KEEP_WORST || ms > WORST.get(WORST.size() - 1).ms()) {
                WORST.add(spike);
                WORST.sort((a, b) -> Double.compare(b.ms(), a.ms()));
                while (WORST.size() > KEEP_WORST) WORST.remove(WORST.size() - 1);
            }
        }
    }

    /** Watcher thread: sleeps; samples the server thread only inside an already slow tick. */
    private static void watch() {
        while (running) {
            try {
                Thread.sleep(Math.max(1, sampleMs));
            } catch (InterruptedException e) {
                if (!running) return;
            }
            long start = tickStart;
            Thread t = serverThread;
            if (start == 0 || t == null || !enabled) continue;
            if ((System.nanoTime() - start) / 1_000_000L < thresholdMs / 2) continue;
            long id = tickId;
            // long spikes: when the sample list is full, keep every other sample and sample half as often,
            // so a 900 ms tick is covered from start to end and costs no more than a short one
            synchronized (LOCK) {
                if (samplesTick != id) {
                    samplesTick = id;
                    samples = new ArrayList<>();
                    stride = 1;
                    seen = 0;
                }
                if (seen++ % stride != 0) continue;
            }
            StackTraceElement[] stack = t.getStackTrace();
            if (tickStart != start) continue; // the tick ended meanwhile
            synchronized (LOCK) {
                if (samplesTick != id) continue;
                samples.add(stack);
                if (samples.size() >= MAX_SAMPLES) {
                    List<StackTraceElement[]> half = new ArrayList<>(MAX_SAMPLES);
                    for (int i = 0; i < samples.size(); i += 2) half.add(samples.get(i));
                    samples = half;
                    stride *= 2;
                }
            }
        }
    }

    // ---------------------------------------------------------------- analysis

    private static Map<String, String> moduleToMod;
    /** Mods whose frames sit inside other code (performance/library mods): never blamed as the cause. */
    private static final Set<String> NOT_OWNERS = Set.of("minecraft", "neoforge", "kestrel", "lithium", "ferritecore",
            "modernfix", "owo", "fancymenu", "camol", "additionalentityattributes", "mixinextras", "architectury", "balm", "framework");

    private static String modOf(StackTraceElement e) {
        String module = e.getModuleName();
        if (module == null) return null;
        if (moduleToMod == null) {
            Map<String, String> m = new HashMap<>();
            for (var file : ModList.get().getModFiles()) {
                try {
                    if (!file.getMods().isEmpty()) m.put(file.getFile().getSecureJar().name(), file.getMods().get(0).getModId());
                } catch (RuntimeException ignored) {
                    // no jar
                }
            }
            moduleToMod = m;
        }
        String mod = moduleToMod.get(module);
        if (mod == null || NOT_OWNERS.contains(mod)) return null;
        return mod;
    }

    /** What vanilla was doing, from the innermost recognisable frame. */
    private static final String[][] PARTS = {
            {"ServerChunkCache", "getChunk", "waiting for a chunk"},
            {"ServerChunkCache", "managedBlock", "waiting for a chunk"},
            {"BlockableEventLoop", "managedBlock", "waiting for a chunk"},
            {"RegionFile", "", "chunk files"},
            {"IOWorker", "", "chunk files"},
            {"ChunkMap", "save", "chunk saving"},
            {"MinecraftServer", "saveEverything", "autosave"},
            {"MinecraftServer", "saveAllChunks", "autosave"},
            {"DimensionDataStorage", "save", "saving mod/world data"},
            {"NaturalSpawner", "", "mob spawning"},
            {"PathFinder", "", "mob pathfinding"},
            {"GoalSelector", "", "mob AI"},
            {"Brain", "tick", "mob AI (brain)"},
            {"Entity", "move", "entity movement"},
            {"BoundTickingBlockEntity", "tick", "machines"},
            {"LevelTicks", "tick", "scheduled block ticks"},
            {"ServerLevel", "tickChunk", "random ticks / weather"},
            {"ServerLevel", "tickNonPassenger", "entities"},
            {"ServerLevel", "tickPassenger", "entities"},
            {"ServerLevel", "tickBlockEntities", "machines"},
            {"ServerChunkCache", "tick", "chunk upkeep"},
            {"ChunkMap", "", "chunk upkeep"},
            {"ServerGamePacketListenerImpl", "", "player packets"},
            {"PlayerList", "", "player list"},
            {"EventBus", "post", "mod events"},
            {"Commands", "", "commands"},
    };

    private static String partOf(StackTraceElement[] stack) {
        for (StackTraceElement e : stack) { // top (innermost) first
            String cls = e.getClassName();
            int dot = cls.lastIndexOf('.');
            String simple = cls.substring(dot + 1);
            int inner = simple.indexOf('$');
            String outer = inner >= 0 ? simple.substring(0, inner) : simple;
            for (String[] p : PARTS) {
                if ((simple.equals(p[0]) || outer.equals(p[0]) || simple.endsWith("$" + p[0])) && e.getMethodName().startsWith(p[1])) return p[2];
            }
        }
        return "other";
    }

    private static final Set<String> CHUNK_GETTERS = Set.of("getChunk", "getChunkNow", "getChunkFuture", "getChunkBlocking",
            "getBlockState", "getFluidState", "getBlockEntity", "getHeight", "hasChunk", "hasChunkAt", "isLoaded",
            "getChunkAt", "getBiome", "getNoiseBiome", "getUncachedNoiseBiome", "getBrightness", "getRawBrightness",
            "getLightEmission", "getMaxLocalRawBrightness", "isEmptyBlock", "getChunkForCollisions", "getBlockStateIfLoaded");

    /**
     * Who asked for a chunk the server thread then had to wait for: the innermost mod (or "vanilla") with the
     * vanilla step around it, and the first frame above the chunk lookups.
     */
    static String chunkWaitCaller(StackTraceElement[] stack) {
        String who = label(stack)[0];
        int last = -1;
        for (int i = 0; i < stack.length; i++) {
            String c = stack[i].getClassName();
            if (c.startsWith("java.") || c.startsWith("jdk.") || c.startsWith("dev.kestrel.")
                    || c.endsWith("ChunkWaitMixin") || CHUNK_GETTERS.contains(stack[i].getMethodName())
                    || stack[i].getMethodName().contains("mixinextras$bridge") || c.contains("BlockableEventLoop")
                    || c.contains("ServerChunkCache")) last = i;
            else if (last >= 0) break;
        }
        int at = Math.min(last + 1, stack.length - 1);
        return at < 0 ? who : who + " at " + shortName(stack[at]);
    }

    /** "mod / part" for one sample, plus the innermost frame of that mod (or the top frame). */
    private static String[] label(StackTraceElement[] stack) {
        String mod = null;
        StackTraceElement where = stack.length > 0 ? stack[0] : null;
        for (StackTraceElement e : stack) {
            String m = modOf(e);
            if (m != null) {
                mod = m;
                where = e;
                break;
            }
        }
        String part = partOf(stack);
        String who = (mod == null ? "vanilla" : mod) + " / " + part;
        String frame = where == null ? "?" : shortName(where);
        return new String[]{who, frame};
    }

    private static String shortName(StackTraceElement e) {
        String c = e.getClassName();
        int dot = c.lastIndexOf('.');
        return c.substring(dot + 1) + "." + e.getMethodName() + (e.getLineNumber() > 0 ? ":" + e.getLineNumber() : "");
    }

    private static List<Map.Entry<String, Integer>> top(Map<String, Integer> counts, int n) {
        return counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(n).toList();
    }

    private static String spikeLine(Spike s) {
        Map<String, Integer> who = new HashMap<>();
        for (StackTraceElement[] st : s.samples) who.merge(label(st)[0], 1, Integer::sum);
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "%s  %.0f ms", s.time, s.ms));
        if (s.gcMs > 0) b.append(String.format(Locale.ROOT, " (GC pause %d ms)", s.gcMs));
        if (s.samples.isEmpty()) {
            b.append(": no samples (too short to catch, or the whole game was paused)");
            return b.toString();
        }
        b.append(": ");
        int total = s.samples.size(), i = 0;
        for (var e : top(who, 3)) {
            if (i++ > 0) b.append(", ");
            b.append(e.getKey()).append(' ').append(e.getValue() * 100 / total).append('%');
        }
        return b.toString();
    }

    // ---------------------------------------------------------------- commands

    private static void registerCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("kestrel")
                .then(Commands.literal("spikes").requires(Access::profiler)
                        .executes(ctx -> show(ctx.getSource(), 8))
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, KEEP))
                                .executes(ctx -> show(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "count"))))
                        .then(Commands.literal("report").executes(ctx -> report(ctx.getSource())))
                        .then(Commands.literal("clear").executes(ctx -> {
                            synchronized (SPIKES) {
                                SPIKES.clear();
                                WORST.clear();
                                spikeCount = normalTicks = 0;
                                worstMs = 0;
                                since = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
                            }
                            ctx.getSource().sendSuccess(() -> Component.literal("Kestrel: spike list cleared."), false);
                            return 1;
                        }))));
    }

    private static int show(CommandSourceStack source, int count) {
        if (!enabled) {
            source.sendFailure(Component.literal("Kestrel: the spike recorder is off (config spikes.recordSpikes)."));
            return 0;
        }
        List<Spike> list;
        long n, normal;
        double worst;
        synchronized (SPIKES) {
            list = new ArrayList<>(SPIKES);
            n = spikeCount;
            normal = normalTicks;
            worst = worstMs;
        }
        String head = String.format(Locale.ROOT, "Kestrel: %d lag spikes (ticks over %d ms) since %s, %.2f%% of ticks, worst %.0f ms.",
                n, thresholdMs, since, 100.0 * n / Math.max(1, n + normal), worst);
        source.sendSuccess(() -> Component.literal(head), false);
        if (list.isEmpty()) return 1;
        source.sendSuccess(() -> Component.literal("Most time in (all kept spikes): " + summary(list)), false);
        List<Spike> last = list.subList(Math.max(0, list.size() - count), list.size());
        for (Spike s : last) {
            String line = spikeLine(s);
            source.sendSuccess(() -> Component.literal("  " + line), false);
        }
        source.sendSuccess(() -> Component.literal("Details: /kestrel spikes report"), false);
        return 1;
    }

    private static String summary(List<Spike> list) {
        Map<String, Integer> who = new HashMap<>();
        int total = 0;
        for (Spike s : list) {
            for (StackTraceElement[] st : s.samples) {
                who.merge(label(st)[0], 1, Integer::sum);
                total++;
            }
        }
        if (total == 0) return "no samples";
        StringBuilder b = new StringBuilder();
        int i = 0;
        for (var e : top(who, 5)) {
            if (i++ > 0) b.append(", ");
            b.append(e.getKey()).append(' ').append(e.getValue() * 100 / total).append('%');
        }
        return b.toString();
    }

    private static void appendSpike(StringBuilder b, Spike s) {
        b.append(spikeLine(s)).append('\n');
        if (s.samples.isEmpty()) {
            b.append('\n');
            return;
        }
        // the most common stacks, trimmed (two for long spikes, which often have more than one cause)
        Map<String, Integer> stacks = new HashMap<>();
        Map<String, StackTraceElement[]> byKey = new HashMap<>();
        for (StackTraceElement[] st : s.samples) {
            StringBuilder k = new StringBuilder();
            for (int i = 0; i < Math.min(12, st.length); i++) k.append(st[i]).append('|');
            stacks.merge(k.toString(), 1, Integer::sum);
            byKey.putIfAbsent(k.toString(), st);
        }
        int shown = 0;
        for (var best : top(stacks, s.ms() >= 200 ? 2 : 1)) {
            if (shown++ > 0 && best.getValue() < 2) break;
            StackTraceElement[] st = byKey.get(best.getKey());
            b.append(String.format(Locale.ROOT, "    %s stack (%d of %d samples):%n", shown == 1 ? "most common" : "next",
                    best.getValue(), s.samples.size()));
            for (int i = 0; i < Math.min(30, st.length); i++) {
                String mod = modOf(st[i]);
                b.append("      ").append(st[i]).append(mod != null ? "  [" + mod + "]" : "").append('\n');
            }
        }
        b.append('\n');
    }

    private static int report(CommandSourceStack source) {
        List<Spike> list, worst;
        synchronized (SPIKES) {
            list = new ArrayList<>(SPIKES);
            worst = new ArrayList<>(WORST);
        }
        StringBuilder b = new StringBuilder();
        b.append(String.format(Locale.ROOT, "Kestrel lag spikes: last %d ticks over %d ms (since %s, %d in total; samples every %d ms once a tick passes %d ms)%n",
                list.size(), thresholdMs, since, spikeCount, sampleMs, thresholdMs / 2));
        b.append("Each sample is one look at what the server thread was doing. 'mod / part' = the innermost mod on the stack and the vanilla step around it.\n\n");
        b.append("All spikes together: ").append(summary(list)).append("\n\n");
        Map<String, Integer> frames = new HashMap<>();
        for (Spike s : list) for (StackTraceElement[] st : s.samples) frames.merge(label(st)[1], 1, Integer::sum);
        b.append("Code most often running (all spikes):\n");
        for (var e : top(frames, 15)) b.append(String.format(Locale.ROOT, "  %4d  %s%n", e.getValue(), e.getKey()));
        b.append('\n');
        b.append("=== Worst spikes since ").append(since).append(" ===\n\n");
        for (Spike s : worst) appendSpike(b, s);
        b.append("=== Last spikes ===\n\n");
        for (Spike s : list) if (!worst.contains(s)) appendSpike(b, s);
        Path file = ServerProfiler.writeReport("spikes", "spikes.txt", b.toString());

        if (file == null) {
            source.sendFailure(Component.literal("Kestrel: couldn't write the spike report (see log)."));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Spike report: " + FMLPaths.GAMEDIR.get().relativize(file)), false);
        KestrelCommon.LOG.info("Kestrel: wrote spike report {}", file);
        return 1;
    }

    /** One line for /kestrel profile. */
    static String profileLine() {
        synchronized (SPIKES) {
            return String.format(Locale.ROOT, "spike recorder: %s; %d spikes since %s, worst %.0f ms (/kestrel spikes)",
                    enabled ? "on (over " + thresholdMs + " ms)" : "off", spikeCount, since, worstMs);
        }
    }
}
