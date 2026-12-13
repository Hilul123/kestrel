package dev.kestrel.neoforge.server;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.kestrel.core.profile.TickReport;
import dev.kestrel.core.profile.TickReport.Category;
import dev.kestrel.neoforge.BusTimer;
import dev.kestrel.neoforge.KestrelCommon;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntityType;
import net.neoforged.bus.api.EventListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.minecraft.server.level.ServerPlayer;
import dev.kestrel.neoforge.mixin.server.PlayerChunkSenderAccessor;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * {@code /kestrel profile [seconds]}: measures how much of each server tick every mod takes,
 * split into its block entities (machines, pipes, ...), entities and event listeners, then
 * prints the top mods and writes the full list to {@code kestrel-reports/}. Nothing is wrapped
 * or timed outside a session. Server thread only.
 */
public final class ServerProfiler {
    private ServerProfiler() {}

    private static volatile boolean active;
    private static Thread serverThread;
    private static final Map<String, LongAdder> events = new ConcurrentHashMap<>();
    private static final Map<EntityType<?>, Stat> entityTypes = new IdentityHashMap<>();
    private static final Map<String, Stat> blockEntityTypes = new HashMap<>();
    private static Map<EventListener, EventListener> undo;
    private static dev.kestrel.core.profile.CallTree listenerTree;
    private static Path listenerReport;
    private static CommandSourceStack requester;
    private static long ticks, targetTicks, tickNanos, tickStart, startNanos;

    /**
     * Open timings (machine, entity or listener), innermost last. Each piece of time is counted
     * once: a mod listener that runs inside a zombie's tick counts for the mod, not the zombie.
     */
    private static final int MAX_DEPTH = 128;
    private static final long[] frameStart = new long[MAX_DEPTH];
    private static final long[] frameChildren = new long[MAX_DEPTH];
    private static int depth;

    /** Parts of the world tick that belong to no mod. */
    public enum WorldPart {
        CHUNK_UPKEEP("chunk upkeep"), SPAWNING("spawning+random ticks"), CHUNK_TASKS("chunk tasks (load/gen)");

        final String label;
        long nanos;
        int open;

        WorldPart(String label) {
            this.label = label;
        }
    }

    private static boolean inTick;
    private static long newChunks, loadedChunks, worstTick, slowTicks;
    /** Chunk sending, summed over players and ticks: chunks sent, waiting to be sent, client-asked rate, unanswered batches. */
    private static long chunksSent, sendSamples, waitingSum, batchesSum;
    private static double desiredSum;
    private static boolean sendStatsBroken;
    /** Chunks within view distance that aren't ready yet, sampled once a second per player. */
    private static long missingSum, viewSum, nearestSum, nearSamples, missingMax, nearestMin;

    private static final class Stat {
        final String mod;
        long nanos, calls;

        Stat(String mod) {
            this.mod = mod;
        }
    }

    public static void register(IEventBus gameBus) {
        gameBus.addListener(RegisterCommandsEvent.class, e -> registerCommand(e.getDispatcher()));
        gameBus.addListener(ServerTickEvent.Pre.class, e -> onTickStart());
        gameBus.addListener(ServerTickEvent.Post.class, e -> onTickEnd(e.getServer()));
        gameBus.addListener(ChunkEvent.Load.class, ServerProfiler::onChunkLoad);
        gameBus.addListener(ChunkWatchEvent.Sent.class, ServerProfiler::onChunkSent);
        gameBus.addListener(ServerStoppingEvent.class, e -> {
            if (active) finish(e.getServer());
        });
    }

    /** True during a session (full or chunks-only), on the server thread: counting only. */
    public static boolean active() {
        return active && Thread.currentThread() == serverThread;
    }

    /** Hot path guard for the timing mixins: full profile only, on the server thread. */
    public static boolean timing() {
        return active && !lite && Thread.currentThread() == serverThread;
    }

    /** Server-thread waits for chunks that weren't ready (only waits over 1 ms count). */
    private static int chunkWaitDepth;
    private static long chunkWaitStart, chunkWaits, chunkWaitNanos, chunkWaitWorst;
    /** Garbage collection during the session. */
    private static long gcCountStart, gcMillisStart;

    public static void chunkWaitStart() {
        if (Thread.currentThread() != serverThread) return;
        if (chunkWaitDepth++ == 0) chunkWaitStart = System.nanoTime();
    }

    public static void chunkWaitEnd() {
        if (chunkWaitDepth == 0 || Thread.currentThread() != serverThread) return;
        if (--chunkWaitDepth > 0) return;
        long took = System.nanoTime() - chunkWaitStart;
        if (took > 1_000_000L) {
            chunkWaits++;
            chunkWaitNanos += took;
            chunkWaitWorst = Math.max(chunkWaitWorst, took);
            // only waits over 1 ms get here (a few per second while flying), so a stack walk is cheap enough
            String caller = SpikeRecorder.chunkWaitCaller(Thread.currentThread().getStackTrace());
            chunkWaitBy.computeIfAbsent(caller, k -> new long[2]);
            long[] c = chunkWaitBy.get(caller);
            c[0]++;
            c[1] += took;
        }
    }

    private static final Map<String, long[]> chunkWaitBy = new HashMap<>();

    static long[] gcTotals() {
        long count = 0, millis = 0;
        for (var gc : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
            // ZGC "... Cycles" and G1 "Concurrent GC" run beside the game: only count what stops it.
            String n = gc.getName();
            if (n.contains("Cycles") || n.contains("Concurrent")) continue;
            count += Math.max(0, gc.getCollectionCount());
            millis += Math.max(0, gc.getCollectionTime());
        }
        return new long[]{count, millis};
    }

    /** {@code /kestrel chunks}: no timing hooks, only counts, so it doesn't slow anything down. */
    private static boolean lite;

    private static void push() {
        if (depth < MAX_DEPTH) {
            frameStart[depth] = System.nanoTime();
            frameChildren[depth] = 0;
        }
        depth++;
    }

    /** Closes the innermost timing; returns its own time without nested timings, or -1. */
    private static long pop() {
        if (depth == 0) return -1;
        depth--;
        if (depth >= MAX_DEPTH) return -1;
        long total = System.nanoTime() - frameStart[depth];
        if (depth > 0 && depth - 1 < MAX_DEPTH) frameChildren[depth - 1] += total;
        return Math.max(0, total - frameChildren[depth]);
    }

    public static void blockEntityStart() {
        push();
    }

    public static void blockEntityEnd(String type) {
        long own = pop();
        if (own < 0) return;
        if (type == null) type = "?";
        Stat stat = blockEntityTypes.computeIfAbsent(type, t -> {
            int colon = t.indexOf(':');
            return new Stat(colon > 0 ? t.substring(0, colon) : "minecraft");
        });
        stat.nanos += own;
        stat.calls++;
    }

    public static void entityStart() {
        push();
    }

    public static void entityEnd(EntityType<?> type) {
        long own = pop();
        if (own < 0) return;
        Stat stat = entityTypes.computeIfAbsent(type, t -> new Stat(EntityType.getKey(t).getNamespace()));
        stat.nanos += own;
        stat.calls++;
    }

    /** Chunk tasks also run between ticks (spare time); only time inside ticks costs TPS. */
    public static void worldStart(WorldPart part) {
        if (!inTick) return;
        part.open++;
        push();
    }

    public static void worldEnd(WorldPart part) {
        if (part.open == 0) return;
        part.open--;
        long own = pop();
        if (own > 0) part.nanos += own;
    }

    private static void sampleChunkSending(MinecraftServer server) {
        if (sendStatsBroken) return;
        try {
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (p.connection == null) continue;
                var sender = (PlayerChunkSenderAccessor) p.connection.chunkSender;
                waitingSum += sender.kestrel$pendingChunks().size();
                desiredSum += sender.kestrel$desiredChunksPerTick();
                batchesSum += sender.kestrel$unacknowledgedBatches();
                sendSamples++;
            }
        } catch (Throwable t) {
            sendStatsBroken = true;
            KestrelCommon.LOG.warn("Kestrel: chunk sending stats unavailable: {}", t.toString());
        }
    }

    private static void sampleMissingChunks(MinecraftServer server) {
        int vd = server.getPlayerList().getViewDistance();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            var chunks = p.serverLevel().getChunkSource();
            var c = p.chunkPosition();
            long missing = 0, inView = 0, nearest = vd + 1;
            for (int dx = -vd; dx <= vd; dx++) {
                for (int dz = -vd; dz <= vd; dz++) {
                    int d2 = dx * dx + dz * dz;
                    if (d2 > vd * vd) continue;
                    inView++;
                    if (chunks.getChunkNow(c.x + dx, c.z + dz) == null) {
                        missing++;
                        nearest = Math.min(nearest, (long) Math.floor(Math.sqrt(d2)));
                    }
                }
            }
            missingSum += missing;
            viewSum += inView;
            missingMax = Math.max(missingMax, missing);
            nearestSum += nearest;
            nearestMin = Math.min(nearestMin, nearest);
            nearSamples++;
        }
    }

    private static void onChunkSent(ChunkWatchEvent.Sent e) {
        if (active()) chunksSent++;
    }

    private static void onChunkLoad(ChunkEvent.Load e) {
        if (!active() || e.getLevel().isClientSide()) return;
        if (e.isNewChunk()) newChunks++;
        else loadedChunks++;
    }

    private static BusTimer.Meter eventMeter(String mod) {
        LongAdder adder = events.computeIfAbsent(mod, k -> new LongAdder());
        return new BusTimer.Meter() {
            public long start() {
                push();
                return 0;
            }

            public void stop(long started) {
                long own = pop();
                if (own > 0) adder.add(own);
            }
        };
    }

    private static void registerCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("kestrel")
                .requires(Access::any)
                .then(Commands.literal("profile").requires(Access::profiler)
                        .executes(ctx -> start(ctx.getSource(), 30, false))
                        .then(Commands.argument("seconds", IntegerArgumentType.integer(5, 600))
                                .executes(ctx -> start(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "seconds"), false)))
                        .then(Commands.literal("stop").executes(ctx -> stop(ctx.getSource()))))
                .then(Commands.literal("chunks").requires(Access::profiler)
                        .executes(ctx -> start(ctx.getSource(), 60, true))
                        .then(Commands.argument("seconds", IntegerArgumentType.integer(5, 600))
                                .executes(ctx -> start(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "seconds"), true)))
                        .then(Commands.literal("stop").executes(ctx -> stop(ctx.getSource())))));
    }

    private static int stop(CommandSourceStack source) {
        if (!active) {
            source.sendFailure(Component.literal("Kestrel: no measurement is running."));
            return 0;
        }
        requester = source;
        finish(source.getServer());
        return 1;
    }

    private static int start(CommandSourceStack source, int seconds, boolean chunksOnly) {
        if (!KestrelConfig.master()) {
            source.sendFailure(Component.literal("Kestrel is switched off on this server (/kestrel power on)."));
            return 0;
        }
        if (!KestrelConfig.hooksActive()) {
            source.sendFailure(Component.literal("Kestrel was off when the server started, so its measuring hooks aren't installed. Restart the server first."));
            return 0;
        }
        if (active) {
            source.sendFailure(Component.literal("Kestrel: a measurement is already running; use /kestrel profile stop."));
            return 0;
        }
        MinecraftServer server = source.getServer();
        serverThread = server.getRunningThread();
        events.clear();
        entityTypes.clear();
        blockEntityTypes.clear();
        depth = 0;
        newChunks = 0;
        loadedChunks = 0;
        worstTick = 0;
        slowTicks = 0;
        MobAi.skipped = 0;
        chunksSent = sendSamples = waitingSum = batchesSum = 0;
        missingSum = viewSum = nearestSum = nearSamples = missingMax = 0;
        nearestMin = Long.MAX_VALUE;
        desiredSum = 0;
        for (WorldPart p : WorldPart.values()) {
            p.nanos = 0;
            p.open = 0;
        }
        lite = chunksOnly;
        chunkWaitDepth = 0;
        chunkWaits = chunkWaitNanos = chunkWaitWorst = 0;
        chunkWaitBy.clear();
        long[] gc = gcTotals();
        gcCountStart = gc[0];
        gcMillisStart = gc[1];
        WorldgenProfiler.start(chunksOnly);
        StructureLayouts.resetStats();
        StructureCaches.resetStats();
        ModFixes.resetStats();
        ChunkPrediction.resetStats();
        FrameGuard.resetStats();
        ChunkSaving.resetStats();
        ChunkEdges.resetStats();
        listenerTree = chunksOnly ? null : new dev.kestrel.core.profile.CallTree("server thread");
        undo = chunksOnly ? null : BusTimer.wrap(net.neoforged.neoforge.common.NeoForge.EVENT_BUS, serverThread, ServerProfiler::eventMeter, listenerTree);
        machinesTimed = !chunksOnly;
        if (machinesTimed) Factories.profileStarted(serverThread);
        if (machinesTimed) EntityParts.start(serverThread);
        ticks = 0;
        tickNanos = 0;
        tickStart = 0;
        targetTicks = seconds * 20L;
        startNanos = System.nanoTime();
        requester = source;
        active = true;
        if (chunksOnly)
            source.sendSuccess(() -> Component.literal("Kestrel: measuring chunk loading for " + seconds + " s (no timing hooks)..."), true);
        else
            source.sendSuccess(() -> Component.literal("Kestrel: profiling the server for " + seconds + " s"
                    + (undo == null ? " (event listeners not included: the client profiler is running)" : "") + "..."), true);
        return 1;
    }

    private static void onTickStart() {
        if (!active) return;
        tickStart = System.nanoTime();
        depth = 0;
        inTick = true;
        for (WorldPart p : WorldPart.values()) p.open = 0;
    }

    private static void onTickEnd(MinecraftServer server) {
        inTick = false;
        if (!active || tickStart == 0) return;
        long took = System.nanoTime() - tickStart;
        tickNanos += took;
        if (took > worstTick) worstTick = took;
        if (took > 50_000_000L) slowTicks++;
        ticks++;
        sampleChunkSending(server);
        if (ticks % 20 == 0) sampleMissingChunks(server);
        if (ticks >= targetTicks) finish(server);
    }

    private static void finish(MinecraftServer server) {
        active = false;
        inTick = false;
        long wall = System.nanoTime() - startNanos;
        boolean listenersTimed = undo != null;
        BusTimer.unwrap(net.neoforged.neoforge.common.NeoForge.EVENT_BUS, undo);
        undo = null;
        Path runDir = newRunDir(lite ? "chunks" : "server profile");
        listenerReport = runDir != null && listenersTimed && listenerTree != null
                ? dev.kestrel.neoforge.ListenerReports.write(runDir, listenerTree, wall / 1e9, "server") : null;
        List<String> listenerLines = listenersTimed && listenerTree != null
                ? dev.kestrel.neoforge.ListenerReports.topLines(listenerTree, wall / 1e9, 40) : List.of();
        listenerTree = null;
        TickReport report = new TickReport(ticks, tickNanos, wall);
        blockEntityTypes.forEach((type, st) -> {
            report.add(Category.BLOCK_ENTITIES, st.mod, st.nanos);
            report.detail("machine " + type, st.nanos, st.calls);
        });
        entityTypes.forEach((type, st) -> {
            report.add(Category.ENTITIES, st.mod, st.nanos);
            report.detail("entity " + EntityType.getKey(type), st.nanos, st.calls);
        });
        events.forEach((mod, n) -> report.add(Category.EVENTS, mod, n.sum()));
        for (WorldPart p : WorldPart.values()) report.world(p.label, p.nanos);
        double secs = Math.max(1e-9, wall / 1e9);
        report.note(String.format(java.util.Locale.ROOT, "chunks: %d newly generated (%.1f/s), %d loaded from disk (%.1f/s)",
                newChunks, newChunks / secs, loadedChunks, loadedChunks / secs));
        if (sendSamples > 0) report.note(String.format(java.util.Locale.ROOT,
                "chunk sending: %.1f chunks/s sent; per player on average %.1f ready but not yet sent, client asks for %.1f per tick, %.1f batches awaiting client reply",
                chunksSent / secs, (double) waitingSum / sendSamples, desiredSum / sendSamples, (double) batchesSum / sendSamples));
        if (nearSamples > 0) report.note(String.format(java.util.Locale.ROOT,
                "chunks not ready within view distance: %.0f of %.0f on average (max %d); nearest missing chunk %.1f chunks away on average, closest %d",
                (double) missingSum / nearSamples, (double) viewSum / nearSamples, missingMax,
                (double) nearestSum / nearSamples, nearestMin));
        report.note(String.format(java.util.Locale.ROOT, "server thread waiting for unready chunks: %d waits, %.0f ms total, worst %.1f ms",
                chunkWaits, chunkWaitNanos / 1e6, chunkWaitWorst / 1e6));
        if (!chunkWaitBy.isEmpty()) {
            StringBuilder w = new StringBuilder("  who asked for those chunks (by wait time):");
            chunkWaitBy.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[1], a.getValue()[1])).limit(8)
                    .forEach(e -> w.append(String.format(java.util.Locale.ROOT, "%n      %6.0f ms  %4d waits  %s",
                            e.getValue()[1] / 1e6, e.getValue()[0], e.getKey())));
            report.note(w.toString());
        }
        long[] gcEnd = gcTotals();
        report.note(String.format(java.util.Locale.ROOT, "garbage collection pauses (whole game): %d, %d ms total",
                gcEnd[0] - gcCountStart, gcEnd[1] - gcMillisStart));
        report.note(String.format(java.util.Locale.ROOT, "lag spikes: %d ticks over 50 ms, worst %.1f ms", slowTicks, worstTick / 1e6));
        report.note(String.format(java.util.Locale.ROOT, "one-at-a-time threads busy: generation queue %.0f%%, light %.0f%% (100%% = bottleneck)",
                100.0 * WorldgenProfiler.queueNanos() / Math.max(1, wall), 100.0 * WorldgenProfiler.lightNanos() / Math.max(1, wall)));
        report.note("parallel world generation: " + (ParallelWorldgen.enabled ? "on, features " + (ParallelWorldgen.features ? "on" : "off")
                + ", " + ParallelWorldgen.threads + " threads, " + ParallelWorldgen.chunkLoads + " chunks at once (" + Runtime.getRuntime().availableProcessors() + " cores)" : "off"));
        report.note(StructureLayouts.statsLine());
        report.note(StructureLayouts.costLine());
        report.note(StructureCaches.statsLine());
        if (machinesTimed) {
            machinesTimed = false;
            extraLines.clear();
            extraLines.addAll(Factories.profileFinished(server, wall, ticks));
            extraLines.add("");
            extraLines.addAll(EntityParts.stop(wall / 1e9, ticks));
        }
        report.note(MobAi.enabled
                ? String.format(java.util.Locale.ROOT, "far-mob AI throttle: on (from %d blocks), %.1f mob AI steps skipped per tick",
                        MobAi.distance, (double) MobAi.skipped / Math.max(1, ticks))
                : "far-mob AI throttle: off");
        report.note(ModFixes.statsLine(ticks));
        report.note(SpikeRecorder.profileLine());
        report.note(ChunkPrediction.statsLine());
        report.note(FrameGuard.statsLine());
        report.note(ChunkSaving.statsLine());
        report.note(ChunkEdges.statsLine());

        List<String> top, all;
        var worldgen = WorldgenProfiler.stop(newChunks).lines(30);
        if (lite) {
            all = new ArrayList<>();
            all.add("Chunk measurement (no timing hooks): " + report.lines(0).get(0));
            report.notes().forEach(n -> all.add("    " + n));
            top = all;
        } else {
            top = new ArrayList<>(report.lines(10));
            top.addAll(report.detailLines(5));
            all = new ArrayList<>(report.lines(0));
            all.add("");
            all.addAll(report.detailLines(60));
            if (!extraLines.isEmpty()) {
                all.add("");
                all.addAll(extraLines);
                top.add(extraLines.get(0));
                top.add("(machine and entity breakdown: see the full report)");
                extraLines.clear();
            }
            if (!worldgen.isEmpty()) {
                all.add("");
                all.addAll(worldgen);
            }
            if (!listenerLines.isEmpty()) {
                all.add("");
                all.add("Event listeners on the server thread (full flamegraph: listeners.html in this folder):");
                all.addAll(listenerLines);
            }
        }
        Path file = write(runDir, all, lite ? "chunks.txt" : "profile.txt");
        CommandSourceStack to = requester;
        requester = null;
        for (String line : top) {
            KestrelCommon.LOG.info("Kestrel {}: {}", lite ? "chunks" : "profile", line);
            if (to != null) to.sendSuccess(() -> Component.literal(line), false);
        }
        if (to != null && file != null)
            to.sendSuccess(() -> Component.literal("Full report: " + FMLPaths.GAMEDIR.get().relativize(file) + " (all runs: kestrel-reports/index.html)"), false);
        Path listeners = listenerReport;
        if (to != null && listeners != null)
            to.sendSuccess(() -> Component.literal("Listener flamegraph: " + FMLPaths.GAMEDIR.get().relativize(listeners) + " (open in a browser)"), false);
    }

    private static boolean machinesTimed;
    private static final List<String> extraLines = new ArrayList<>();

    /** Writes a one-file report into its own run folder; returns the file or null. */
    static Path writeReport(String type, String name, String content) {
        return write(newRunDir(type), List.of(content.split("\n", -1)), name);
    }

    private static Path newRunDir(String type) {
        try {
            return dev.kestrel.neoforge.ReportDirs.newRun(type);
        } catch (IOException e) {
            KestrelCommon.LOG.warn("Kestrel: couldn't create the report folder", e);
            return null;
        }
    }

    private static Path write(Path dir, List<String> lines, String name) {
        if (dir == null) return null;
        try {
            Path file = dir.resolve(name);
            Files.write(file, lines);
            dev.kestrel.neoforge.ReportDirs.writeIndex();
            return file;
        } catch (IOException e) {
            KestrelCommon.LOG.warn("Kestrel: couldn't write the profile report", e);
            return null;
        }
    }
}
