package dev.kestrel.neoforge.server;

import dev.kestrel.neoforge.KestrelCommon;
import dev.kestrel.neoforge.mixin.server.LevelTickersAccessor;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Measures machines (ticking block entities) without changing how they run:
 * <ul>
 *   <li>During {@code /kestrel profile}: machine time split into "near a player" and "outside every
 *       player's range" (only ticking because a chunk loader keeps the chunk loaded).</li>
 *   <li>{@code /kestrel factories}: the accuracy check for "simulate instead of tick". It finds groups of
 *       connected machines outside player range, reads their inventories, tanks and energy three times,
 *       predicts the third reading from the first two (steady rates, clamped to empty/full) and compares
 *       with reality. It also counts blocks the group changes in the world and its tick cost. Nothing is
 *       frozen or skipped; this only shows which factories could be simulated safely and what it would save.</li>
 * </ul>
 * "Range" is the server's simulation distance unless factories.range in the config overrides it.
 */
public final class Factories {
    private Factories() {}

    private static final int MAX_GROUP = 4096;
    private static final int MAX_SLOTS = 2048;

    // ---- timing (shared by the profiler and the factory check) ----------------------------

    private static volatile boolean recording;
    private static volatile boolean watchingBlocks;
    private static volatile Thread serverThread;
    private static int users;

    private static final class TypeStat {
        long nanosNear, nanosFar, callsNear, callsFar;
    }

    private static final Map<String, TypeStat> types = new HashMap<>();
    private static final Map<Level, Long2LongOpenHashMap> posNanos = new IdentityHashMap<>();
    private static final Map<Level, Long2LongOpenHashMap> blockChanges = new IdentityHashMap<>();

    public static boolean recording() {
        return recording && Thread.currentThread() == serverThread;
    }

    public static boolean watchingBlocks() {
        return watchingBlocks && Thread.currentThread() == serverThread;
    }

    private static synchronized void startRecording(Thread thread) {
        if (users++ == 0) {
            types.clear();
            posNanos.clear();
        }
        serverThread = thread;
        recording = true;
    }

    private static synchronized void stopRecording() {
        if (--users <= 0) {
            users = 0;
            recording = false;
        }
    }

    /** The machine whose tick is running right now (server thread only), so block changes can be blamed exactly. */
    private static Level currentLevel;
    private static long currentPos;

    public static void tickStart(Level level, TickingBlockEntity ticker) {
        BlockPos pos = ticker.getPos();
        if (pos == null) return; // some mods' tickers (and removed ones) report no position
        currentLevel = level;
        currentPos = pos.asLong();
    }

    public static void tickEnd() {
        currentLevel = null;
    }

    public static void record(Level level, TickingBlockEntity ticker, long nanos) {
        if (!(level instanceof ServerLevel server)) return;
        BlockPos pos = ticker.getPos();
        if (pos == null) return; // some mods' tickers (and removed ones) report no position
        if (!server.shouldTickBlocksAt(pos)) return; // loaded but not ticking (edge of view distance): its tick does nothing
        boolean far = unattended(server, pos.getX() >> 4, pos.getZ() >> 4);
        String type = ticker.getType();
        TypeStat s = types.computeIfAbsent(type == null ? "?" : type, k -> new TypeStat());
        if (far) {
            s.nanosFar += nanos;
            s.callsFar++;
        } else {
            s.nanosNear += nanos;
            s.callsNear++;
        }
        if (run != null) posNanos.computeIfAbsent(level, k -> new Long2LongOpenHashMap()).addTo(pos.asLong(), nanos);
    }

    /** Counts a block replaced by a different block, blamed on the machine whose tick did it (if any). */
    public static void blockChanged(LevelChunk chunk, BlockPos pos, BlockState state) {
        Level level = chunk.getLevel();
        if (level.isClientSide() || currentLevel != level) return; // not caused by a machine (mobs, crops, random ticks)
        if (chunk.getBlockState(pos).getBlock() == state.getBlock()) return; // same block, new state (a furnace lighting up)
        blockChanges.computeIfAbsent(level, k -> new Long2LongOpenHashMap()).addTo(currentPos, 1);
    }

    /** Range in chunks: the config value, or the server's simulation distance. */
    static int range(MinecraftServer server) {
        int configured = 0;
        try {
            configured = KestrelConfig.FACTORY_RANGE.get();
        } catch (IllegalStateException notLoaded) {
            // automatic
        }
        return configured > 0 ? configured : server.getPlayerList().getSimulationDistance();
    }

    static boolean unattended(ServerLevel level, int cx, int cz) {
        int range = range(level.getServer());
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator()) continue;
            int px = p.getBlockX() >> 4, pz = p.getBlockZ() >> 4;
            if (Math.max(Math.abs(px - cx), Math.abs(pz - cz)) <= range) return false;
        }
        return true;
    }

    // ---- profiler integration ---------------------------------------------------------------

    public static void profileStarted(Thread thread) {
        startRecording(thread);
    }

    /** Report lines for /kestrel profile. */
    public static List<String> profileFinished(MinecraftServer server, long wallNanos, long ticks) {
        List<String> out = new ArrayList<>();
        synchronized (Factories.class) {
            double secs = wallNanos / 1e9;
            long near = 0, far = 0;
            for (TypeStat s : types.values()) {
                near += s.nanosNear;
                far += s.nanosFar;
            }
            out.add(String.format(Locale.ROOT, "machines (block entities): %.1f ms/s near players, %.1f ms/s outside every player's range"
                    + " (range %d chunks; only ticking because chunks are force-loaded)", near / 1e6 / secs, far / 1e6 / secs, range(server)));
            List<Map.Entry<String, TypeStat>> sorted = new ArrayList<>(types.entrySet());
            sorted.sort(Comparator.comparingLong((Map.Entry<String, TypeStat> e) -> -(e.getValue().nanosFar + e.getValue().nanosNear)));
            for (int i = 0; i < Math.min(12, sorted.size()); i++) {
                TypeStat s = sorted.get(i).getValue();
                out.add(String.format(Locale.ROOT, "  %-45s %6.2f ms/s total, outside range %6.2f ms/s (~%d machines near, ~%d outside)",
                        sorted.get(i).getKey(), (s.nanosNear + s.nanosFar) / 1e6 / secs, s.nanosFar / 1e6 / secs,
                        Math.round(s.callsNear / (double) Math.max(1, ticks)), Math.round(s.callsFar / (double) Math.max(1, ticks))));
            }
        }
        stopRecording();
        return out;
    }

    // ---- the factory accuracy check -------------------------------------------------------

    private static final class Group {
        final ServerLevel level;
        final List<BlockPos> members = new ArrayList<>();
        final Map<String, Integer> typeCounts = new HashMap<>();
        int ticking;
        boolean touchesPlayers, tooBig;
        final Map<String, Double> caps = new HashMap<>();
        final List<Map<String, Double>> snaps = new ArrayList<>();
        int minCx = Integer.MAX_VALUE, maxCx = Integer.MIN_VALUE, minCz = Integer.MAX_VALUE, maxCz = Integer.MIN_VALUE;
        // results
        double accuracy = 100, costMsPerS, itemsPerMin, energyPerTick;
        long changes;
        boolean idle, settled;
        final List<String> worst = new ArrayList<>();
        final Map<String, Integer> changers = new java.util.TreeMap<>();
        String accuracyDetail = "";
        String verdict = "";

        Group(ServerLevel level) {
            this.level = level;
        }
    }

    private static final class Run {
        final MinecraftServer server;
        final CommandSourceStack source;
        final int seconds;
        final long startNanos = System.nanoTime();
        final List<Group> groups;
        int phase; // snapshots taken

        Run(MinecraftServer server, CommandSourceStack source, int seconds, List<Group> groups) {
            this.server = server;
            this.source = source;
            this.seconds = seconds;
            this.groups = groups;
        }
    }

    private static volatile Run run;

    public static void register(IEventBus gameBus) {
        gameBus.addListener(ServerTickEvent.Post.class, e -> {
            Run r = run;
            if (r != null && e.getServer() == r.server) tick(r);
        });
    }

    public static boolean running() {
        return run != null;
    }

    static int start(CommandSourceStack source, int seconds) {
        if (!KestrelConfig.master()) {
            source.sendFailure(Component.literal("Kestrel is switched off on this server (/kestrel power on)."));
            return 0;
        }
        if (!KestrelConfig.hooksActive()) {
            source.sendFailure(Component.literal("Kestrel was off when the server started, so its hooks aren't installed. Restart the server first."));
            return 0;
        }
        if (run != null) {
            source.sendFailure(Component.literal("Kestrel: the factory check is already running (/kestrel factories stop)."));
            return 0;
        }
        MinecraftServer server = source.getServer();
        List<Group> groups = discover(server);
        if (groups.isEmpty()) {
            source.sendSuccess(() -> Component.literal("Kestrel: no machines are ticking outside every player's range (range "
                    + range(server) + " chunks), so there is nothing to check. Machines only tick there in force-loaded chunks."), false);
            return 1;
        }
        for (Group g : groups) g.snaps.add(snapshot(g));
        blockChanges.clear();
        watchingBlocks = true;
        startRecording(server.getRunningThread());
        run = new Run(server, source, seconds, groups);
        run.phase = 1;
        int machines = groups.stream().mapToInt(g -> g.members.size()).sum();
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Kestrel: checking %d machine group(s) (%d blocks) outside player range for %d s (2 x %d s). Nothing is changed;"
                        + " stay away from them (more than %d chunks) until it's done.", groups.size(), machines, seconds * 2, seconds, range(server))), true);
        return 1;
    }

    static int stop(CommandSourceStack source) {
        if (run == null) {
            source.sendFailure(Component.literal("Kestrel: the factory check isn't running."));
            return 0;
        }
        end();
        source.sendSuccess(() -> Component.literal("Kestrel: factory check stopped."), true);
        return 1;
    }

    private static void end() {
        run = null;
        watchingBlocks = false;
        stopRecording();
    }

    private static void tick(Run r) {
        double elapsed = (System.nanoTime() - r.startNanos) / 1e9;
        if (r.phase == 1 && elapsed >= r.seconds) {
            for (Group g : r.groups) g.snaps.add(snapshot(g));
            r.phase = 2;
            r.source.sendSuccess(() -> Component.literal("Kestrel: factory check half done."), false);
        } else if (r.phase == 2 && elapsed >= 2.0 * r.seconds) {
            for (Group g : r.groups) g.snaps.add(snapshot(g));
            try {
                finish(r, elapsed);
            } catch (RuntimeException e) {
                KestrelCommon.LOG.error("Kestrel: factory check failed", e);
                r.source.sendFailure(Component.literal("Kestrel: factory check failed: " + e));
            } finally {
                end();
            }
        }
    }

    private static List<Group> discover(MinecraftServer server) {
        List<Group> groups = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            LongOpenHashSet seeds = new LongOpenHashSet();
            for (TickingBlockEntity t : new ArrayList<>(((LevelTickersAccessor) level).kestrel$blockEntityTickers())) {
                if (t.isRemoved()) continue;
                BlockPos p = t.getPos();
                if (p == null || !level.shouldTickBlocksAt(p)) continue; // loaded but not ticking
                if (unattended(level, p.getX() >> 4, p.getZ() >> 4)) seeds.add(p.asLong());
            }
            LongOpenHashSet visited = new LongOpenHashSet();
            for (long seed : seeds) {
                if (visited.contains(seed)) continue;
                Group g = new Group(level);
                ArrayDeque<BlockPos> queue = new ArrayDeque<>();
                queue.add(BlockPos.of(seed));
                visited.add(seed);
                while (!queue.isEmpty() && g.members.size() < MAX_GROUP) {
                    BlockPos pos = queue.poll();
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be == null) continue;
                    g.members.add(pos);
                    if (seeds.contains(pos.asLong())) g.ticking++;
                    var key = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
                    g.typeCounts.merge(key == null ? "?" : key.toString(), 1, Integer::sum);
                    int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
                    g.minCx = Math.min(g.minCx, cx);
                    g.maxCx = Math.max(g.maxCx, cx);
                    g.minCz = Math.min(g.minCz, cz);
                    g.maxCz = Math.max(g.maxCz, cz);
                    for (Direction d : Direction.values()) {
                        BlockPos n = pos.relative(d);
                        if (visited.contains(n.asLong()) || !level.isLoaded(n)) continue;
                        if (level.getBlockEntity(n) == null) continue;
                        visited.add(n.asLong());
                        if (!unattended(level, n.getX() >> 4, n.getZ() >> 4)) {
                            g.touchesPlayers = true;
                            continue;
                        }
                        queue.add(n);
                    }
                }
                if (!queue.isEmpty()) g.tooBig = true;
                if (g.ticking > 0) groups.add(g);
            }
        }
        return groups;
    }

    private static <T> T cap(ServerLevel level, BlockCapability<T, Direction> c, BlockPos pos) {
        T t = level.getCapability(c, pos, null);
        if (t != null) return t;
        for (Direction d : Direction.values()) {
            t = level.getCapability(c, pos, d);
            if (t != null) return t;
        }
        return null;
    }

    private static Map<String, Double> snapshot(Group g) {
        Map<String, Double> out = new HashMap<>();
        for (BlockPos pos : g.members) {
            String p = pos.getX() + "," + pos.getY() + "," + pos.getZ();
            try {
                IItemHandler items = cap(g.level, Capabilities.ItemHandler.BLOCK, pos);
                if (items != null) {
                    if (items.getSlots() > MAX_SLOTS) {
                        g.tooBig = true;
                    } else {
                        for (int i = 0; i < items.getSlots(); i++) {
                            ItemStack s = items.getStackInSlot(i);
                            if (!s.isEmpty()) out.merge(p + "|i|" + BuiltInRegistries.ITEM.getKey(s.getItem()), (double) s.getCount(), Double::sum);
                        }
                    }
                }
                IEnergyStorage energy = cap(g.level, Capabilities.EnergyStorage.BLOCK, pos);
                if (energy != null) {
                    out.put(p + "|e", (double) energy.getEnergyStored());
                    g.caps.put(p + "|e", (double) energy.getMaxEnergyStored());
                }
                IFluidHandler fluids = cap(g.level, Capabilities.FluidHandler.BLOCK, pos);
                if (fluids != null) {
                    for (int i = 0; i < fluids.getTanks(); i++) {
                        FluidStack f = fluids.getFluidInTank(i);
                        if (f.isEmpty()) continue;
                        String k = p + "|f|" + BuiltInRegistries.FLUID.getKey(f.getFluid());
                        out.merge(k, (double) f.getAmount(), Double::sum);
                        g.caps.merge(k, (double) fluids.getTankCapacity(i), Double::sum);
                    }
                }
            } catch (RuntimeException | LinkageError e) {
                // one odd block shouldn't stop the check
            }
        }
        return out;
    }

    private static void finish(Run r, double elapsed) {
        Long2LongOpenHashMap changes = null;
        double totalCost = 0, freezableCost = 0;
        int freezable = 0;
        for (Group g : r.groups) {
            Map<String, Double> s0 = g.snaps.get(0), s1 = g.snaps.get(1), s2 = g.snaps.get(2);
            Set<String> keys = new HashSet<>(s0.keySet());
            keys.addAll(s1.keySet());
            keys.addAll(s2.keySet());
            double err = 0, actualMove = 0, predictedMove = 0, firstMove = 0, items = 0, energy = 0;
            // per kind (items, fluids, energy): error, actual and predicted movement; FE and item counts don't mix
            double[][] kind = new double[3][3];
            List<double[]> misses = new ArrayList<>();
            List<String> missKeys = new ArrayList<>();
            for (String k : keys) {
                double v0 = s0.getOrDefault(k, 0.0), v1 = s1.getOrDefault(k, 0.0), v2 = s2.getOrDefault(k, 0.0);
                double pred = Math.max(0, v1 + (v1 - v0));
                Double cap = g.caps.get(k);
                if (cap != null && cap > 0) pred = Math.min(cap, pred);
                int kd = k.contains("|i|") ? 0 : k.contains("|f|") ? 1 : 2;
                double miss = Math.abs(pred - v2);
                // Energy buffers of powered machines wobble just below full; under 1% of the buffer is noise, not a wrong rate.
                if (kd == 2 && cap != null && cap > 0 && miss <= cap * 0.01) miss = 0;
                kind[kd][0] += miss;
                kind[kd][1] += Math.abs(v2 - v1);
                kind[kd][2] += Math.abs(pred - v1);
                err += miss;
                firstMove += Math.abs(v1 - v0);
                if (miss > 0) {
                    misses.add(new double[]{Math.abs(pred - v2), v0, v1, v2, pred});
                    missKeys.add(k);
                }
                actualMove += Math.abs(v2 - v1);
                predictedMove += Math.abs(pred - v1);
                if (k.contains("|i|")) items += Math.abs(v2 - v1);
                if (k.endsWith("|e")) energy += Math.abs(v2 - v1);
            }
            double denom = Math.max(actualMove, predictedMove);
            g.idle = denom == 0;
            g.accuracy = 100;
            String[] names = {"items", "fluids", "energy"};
            StringBuilder perKind = new StringBuilder();
            for (int kd = 0; kd < 3; kd++) {
                double d = Math.max(kind[kd][1], kind[kd][2]);
                if (d == 0 && kind[kd][0] == 0) continue;
                double acc = d == 0 ? 0 : Math.max(0, 100 * (1 - kind[kd][0] / d));
                g.accuracy = Math.min(g.accuracy, acc);
                perKind.append(perKind.length() == 0 ? "" : ", ").append(names[kd]).append(' ').append(Math.round(acc)).append('%');
            }
            g.accuracyDetail = perKind.toString();
            g.settled = actualMove == 0 && firstMove > 0;
            Integer[] order = new Integer[misses.size()];
            for (int i = 0; i < order.length; i++) order[i] = i;
            java.util.Arrays.sort(order, (a, b) -> Double.compare(misses.get(b)[0], misses.get(a)[0]));
            for (int i = 0; i < Math.min(3, order.length); i++) {
                double[] m = misses.get(order[i]);
                g.worst.add(String.format(Locale.ROOT, "%s: %.0f -> %.0f -> %.0f (predicted %.0f)", missKeys.get(order[i]), m[1], m[2], m[3], m[4]));
            }
            g.itemsPerMin = items * 60 / r.seconds;
            g.energyPerTick = energy / (r.seconds * 20.0);

            Long2LongOpenHashMap pn = posNanos.get(g.level);
            long nanos = 0;
            if (pn != null) for (BlockPos p : g.members) nanos += pn.get(p.asLong());
            g.costMsPerS = nanos / 1e6 / elapsed;
            totalCost += g.costMsPerS;

            Long2LongOpenHashMap bc = blockChanges.get(g.level);
            if (bc != null)
                for (BlockPos p : g.members) {
                    long c = bc.get(p.asLong());
                    if (c == 0) continue;
                    g.changes += c;
                    BlockEntity be = g.level.getBlockEntity(p);
                    var key = be == null ? null : BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
                    g.changers.merge(key == null ? "?" : key.toString(), 1, Integer::sum);
                }

            if (g.touchesPlayers) g.verdict = "no: connected to machines inside a player's range";
            else if (g.changes > 0) g.verdict = "no: " + g.changers + " change blocks in the world (" + g.changes
                    + " times); keep those apart from the rest (not touching) to check the rest";
            else if (g.tooBig) g.verdict = "unsure: too big to read completely (huge storage or > " + MAX_GROUP + " blocks)";
            else if (g.settled) g.verdict = "maybe: it changed in the first half, then stopped (still starting up, or something filled up/ran out); run again";
            else if (g.accuracy >= 95) g.verdict = g.idle ? "yes (idle: nothing moved)" : "yes";
            else if (g.accuracy >= 80) g.verdict = "maybe: mostly steady";
            else g.verdict = "no: flows aren't steady";
            if (g.verdict.startsWith("yes")) {
                freezable++;
                freezableCost += g.costMsPerS;
            }
        }
        r.groups.sort(Comparator.comparingDouble((Group g) -> -g.costMsPerS));

        StringBuilder full = new StringBuilder();
        full.append(String.format(Locale.ROOT, "Kestrel factory check: %d groups outside player range (range %d chunks), 2 x %d s%n",
                r.groups.size(), range(r.server), r.seconds));
        full.append(String.format(Locale.ROOT, "Machine time of these groups: %.2f ms/s. Could be simulated instead of ticked: %d groups, %.2f ms/s"
                + " (%.1f%% of a tick budget).%n", totalCost, freezable, freezableCost, freezableCost / 10.0));
        full.append("Accuracy = how well 'steady rates from the first half' predicted the second half's inventories, tanks and energy.\n");
        full.append("Nothing was frozen or skipped; everything ticked normally.\n");
        full.append("Block changes are counted only when a machine's own tick makes them, and blamed on that machine.\n\n");
        int small = 0;
        double smallCost = 0;
        for (Group g : r.groups) {
            if (g.costMsPerS < 0.05 && g.itemsPerMin == 0 && g.energyPerTick == 0 && g.changes == 0) {
                small++;
                smallCost += g.costMsPerS;
                continue;
            }
            BlockPos first = g.members.get(0);
            List<Map.Entry<String, Integer>> tc = new ArrayList<>(g.typeCounts.entrySet());
            tc.sort(Comparator.comparingInt((Map.Entry<String, Integer> e) -> -e.getValue()));
            StringBuilder types = new StringBuilder();
            for (int i = 0; i < Math.min(4, tc.size()); i++)
                types.append(i == 0 ? "" : ", ").append(tc.get(i).getValue()).append("x ").append(tc.get(i).getKey());
            full.append(String.format(Locale.ROOT, "%s %d %d %d: %d blocks (%d ticking) | %.2f ms/s | accuracy %.0f%%%s | %.0f items/min, %.0f FE/t moved | %s%n    %s%n",
                    g.level.dimension().location(), first.getX(), first.getY(), first.getZ(), g.members.size(), g.ticking,
                    g.costMsPerS, g.accuracy, g.accuracyDetail.isEmpty() ? "" : " (" + g.accuracyDetail + ")",
                    g.itemsPerMin, g.energyPerTick, g.verdict, types));
            for (String w : g.worst) full.append("    off: ").append(w).append('\n');
        }
        if (small > 0)
            full.append(String.format(Locale.ROOT, "%n+ %d small idle groups (chests, spawners, campfires, nests...) under 0.05 ms/s each, %.2f ms/s together%n", small, smallCost));

        Path file = ServerProfiler.writeReport("factories", "factories.txt", full.toString());
        double total = totalCost;
        double frozen = freezableCost;
        int n = freezable;
        r.source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "Kestrel factory check: %d group(s) outside player range cost %.2f ms/s; %d could be simulated safely, saving %.2f ms/s.",
                r.groups.size(), total, n, frozen)), false);
        for (int i = 0; i < Math.min(5, r.groups.size()); i++) {
            Group g = r.groups.get(i);
            BlockPos p = g.members.get(0);
            r.source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "  %d %d %d: %.2f ms/s, accuracy %.0f%%, %s",
                    p.getX(), p.getY(), p.getZ(), g.costMsPerS, g.accuracy, g.verdict)), false);
        }
        if (file != null)
            r.source.sendSuccess(() -> Component.literal("Full report: " + net.neoforged.fml.loading.FMLPaths.GAMEDIR.get().relativize(file)), false);
    }
}
