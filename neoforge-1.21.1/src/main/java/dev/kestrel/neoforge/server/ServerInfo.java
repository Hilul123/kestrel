package dev.kestrel.neoforge.server;

import dev.kestrel.neoforge.KestrelCommon;
import dev.kestrel.neoforge.net.ServerInfoPayloads;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.DedicatedServerProperties;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Answers the client's "Server info" screen: CPU, cores, memory, TPS, server settings and
 * Kestrel's own settings. Costs nothing until a player with Kestrel opens the screen (then one
 * answer per second at most). The owner can switch it off or limit it to operators.
 */
public final class ServerInfo {
    private ServerInfo() {}

    private static final int WINDOW = 1201; // tick timestamps for TPS over 1 minute
    private static final long[] tickNanos = new long[WINDOW];
    private static int tickCount;
    private static final long[] chunkSeconds = new long[60]; // new chunks generated per second, last minute
    private static long chunkSecond;
    private static volatile String regionFiles = "counting...";
    private static long regionCheckedAt;
    private static final Map<UUID, Long> lastAnswer = new WeakHashMap<>();
    private static long startedAt = System.nanoTime();

    public static void registerModBus(IEventBus modBus) {
        modBus.addListener(RegisterPayloadHandlersEvent.class, ServerInfo::registerPayloads);
    }

    public static void register(IEventBus gameBus) {
        gameBus.addListener(ServerTickEvent.Post.class, e -> tickNanos[tickCount++ % WINDOW] = System.nanoTime());
        gameBus.addListener(ChunkEvent.Load.class, ServerInfo::onChunk);
        gameBus.addListener(ServerStartedEvent.class, e -> {
            startedAt = System.nanoTime();
            tickCount = 0;
            regionCheckedAt = 0;
        });
    }

    private static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar r = event.registrar("1").optional();
        r.playToServer(ServerInfoPayloads.Request.TYPE, ServerInfoPayloads.Request.CODEC, ServerInfo::onRequest);
        r.playToClient(ServerInfoPayloads.Info.TYPE, ServerInfoPayloads.Info.CODEC, (info, ctx) -> {
            ServerInfoPayloads.latest = info.lines();
            ServerInfoPayloads.latestAtNanos = System.nanoTime();
        });
    }

    private static void onChunk(ChunkEvent.Load e) {
        if (e.getLevel().isClientSide() || !e.isNewChunk()) return;
        long second = System.nanoTime() / 1_000_000_000L;
        if (second != chunkSecond) {
            for (long s = chunkSecond + 1; s <= second && s - chunkSecond <= 60; s++) chunkSeconds[(int) (s % 60)] = 0;
            chunkSecond = second;
        }
        chunkSeconds[(int) (second % 60)]++;
    }

    private static void onRequest(ServerInfoPayloads.Request request, IPayloadContext ctx) {
        if (!(ctx.player() instanceof ServerPlayer player)) return;
        long now = System.nanoTime();
        Long last = lastAnswer.get(player.getUUID());
        if (last != null && now - last < 500_000_000L) return;
        lastAnswer.put(player.getUUID(), now);
        List<String> lines;
        if (!KestrelConfig.master()) {
            lines = List.of("Server\tShared\tno (Kestrel is switched off on this server)");
        } else if (!KestrelConfig.SERVER_INFO.get()) {
            lines = List.of("Server\tShared\tno (the server owner switched this off)");
        } else if (KestrelConfig.SERVER_INFO_OPS_ONLY.get() && !player.hasPermissions(2)) {
            lines = List.of("Server\tShared\tonly with operators on this server");
        } else {
            lines = new ArrayList<>(collect(player.server));
            Access.Role role = Access.role(player.createCommandSourceStack());
            lines.add(0, "Kestrel on the server\tYour Kestrel rights\t" + switch (role) {
                case NONE -> "none (view only)";
                case PROFILER -> "profiler (/kestrel profile, /kestrel chunks)";
                case ADMIN -> "admin (/kestrel config list | set | undo)";
                case OWNER -> "owner (everything, /kestrel access)";
            });
        }
        PacketDistributor.sendToPlayer(player, new ServerInfoPayloads.Info(lines));
    }

    private static List<String> collect(MinecraftServer server) {
        List<String> out = new ArrayList<>();
        try {
            hardware(out);
            performance(server, out);
            settings(server, out);
            world(server, out);
            kestrel(out);
        } catch (RuntimeException e) {
            KestrelCommon.LOG.warn("Kestrel: server info failed", e);
            out.add("Server\tError\t" + e);
        }
        return out;
    }

    private static void add(List<String> out, String section, String label, Object value) {
        out.add(section + "\t" + label + "\t" + value);
    }

    // ---- hardware -------------------------------------------------------------------------

    private static String cpuModel;
    private static int hostThreads;

    private static void hardware(List<String> out) {
        String s = "Hardware";
        if (cpuModel == null) readCpuInfo();
        add(out, s, "CPU", cpuModel);
        int jvm = Runtime.getRuntime().availableProcessors();
        add(out, s, "Cores the server may use", jvm + (hostThreads > jvm ? " (host machine has " + hostThreads + " threads)" : ""));
        String quota = cgroupCpuQuota();
        if (quota != null) add(out, s, "CPU limit (container)", quota);
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            double proc = os.getProcessCpuLoad(), all = os.getCpuLoad();
            if (proc >= 0) add(out, s, "CPU use by the server", pct(proc) + " of all cores");
            if (all >= 0) add(out, s, "CPU use, whole machine", pct(all));
            add(out, s, "Machine memory", mib(os.getTotalMemorySize()) + " (" + mib(os.getFreeMemorySize()) + " free)");
        }
        double load = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();
        if (load >= 0) add(out, s, "Load average (1 min)", String.format("%.2f", load));
        add(out, s, "OS", System.getProperty("os.name") + " " + System.getProperty("os.arch"));
    }

    private static void readCpuInfo() {
        cpuModel = System.getenv().getOrDefault("PROCESSOR_IDENTIFIER", System.getProperty("os.arch"));
        try {
            Path p = Path.of("/proc/cpuinfo");
            if (!Files.isReadable(p)) return;
            int threads = 0;
            String model = null;
            for (String line : Files.readAllLines(p)) {
                if (line.startsWith("processor")) threads++;
                else if (model == null && (line.startsWith("model name") || line.startsWith("Model")) && line.contains(":"))
                    model = line.substring(line.indexOf(':') + 1).trim();
            }
            if (model != null) cpuModel = model;
            hostThreads = threads;
        } catch (IOException | RuntimeException ignored) {
            // keep the fallback
        }
    }

    private static String cgroupCpuQuota() {
        try {
            Path v2 = Path.of("/sys/fs/cgroup/cpu.max");
            if (Files.isReadable(v2)) {
                String[] parts = Files.readString(v2).trim().split("\\s+");
                if (parts.length == 2 && !parts[0].equals("max"))
                    return String.format("%.1f cores", Double.parseDouble(parts[0]) / Double.parseDouble(parts[1]));
                return "none";
            }
            Path q = Path.of("/sys/fs/cgroup/cpu/cpu.cfs_quota_us"), per = Path.of("/sys/fs/cgroup/cpu/cpu.cfs_period_us");
            if (Files.isReadable(q) && Files.isReadable(per)) {
                long quota = Long.parseLong(Files.readString(q).trim());
                if (quota <= 0) return "none";
                return String.format("%.1f cores", quota / Double.parseDouble(Files.readString(per).trim()));
            }
        } catch (IOException | RuntimeException ignored) {
            // unknown
        }
        return null;
    }

    // ---- performance ----------------------------------------------------------------------

    private static void performance(MinecraftServer server, List<String> out) {
        String s = "Performance";
        add(out, s, "TPS (last 5 s)", tps(100));
        add(out, s, "TPS (last minute)", tps(1200));
        double avg = server.getAverageTickTimeNanos() / 1e6;
        long max = 0;
        for (long t : server.getTickTimesNanos()) max = Math.max(max, t);
        add(out, s, "Tick time (avg / max, last 100)", String.format("%.1f / %.1f ms (20 TPS needs < 50)", avg, max / 1e6));
        long gen5 = 0, gen60 = 0, second = System.nanoTime() / 1_000_000_000L;
        for (int i = 1; i < 60; i++) {
            long sec = second - i;
            if (second - chunkSecond > 60 || sec > chunkSecond) continue;
            long n = chunkSeconds[(int) (sec % 60)];
            gen60 += n;
            if (i <= 5) gen5 += n;
        }
        add(out, s, "New chunks generated", String.format("%.1f/s (5 s), %.1f/s (1 min)", gen5 / 5.0, gen60 / 59.0));
        Runtime rt = Runtime.getRuntime();
        add(out, s, "Memory (used / max)", mib(rt.totalMemory() - rt.freeMemory()) + " / " + mib(rt.maxMemory()));
        long gcCount = 0, gcMs = 0;
        for (var gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (gc.getName().contains("Cycles") || gc.getName().contains("Concurrent")) continue;
            gcCount += Math.max(0, gc.getCollectionCount());
            gcMs += Math.max(0, gc.getCollectionTime());
        }
        double upMin = (System.nanoTime() - startedAt) / 6e10;
        add(out, s, "GC pauses", upMin > 0.5
                ? String.format("%.1f s per minute (%d total)", gcMs / 1000.0 / upMin, gcCount)
                : gcCount + " total");
        add(out, s, "Uptime", String.format("%.0f min", upMin));
    }

    /** TPS over the last {@code ticks} ticks (20 while there is too little data). */
    static double tpsValue(int ticks) {
        int have = Math.min(tickCount, WINDOW) - 1;
        if (have < 20) return 20;
        int n = Math.min(ticks, have);
        long newest = tickNanos[(tickCount - 1) % WINDOW], oldest = tickNanos[(tickCount - 1 - n) % WINDOW];
        double seconds = (Math.max(newest, System.nanoTime() - 50_000_000L) - oldest) / 1e9;
        return Math.min(20.0, n / seconds);
    }

    private static String tps(int ticks) {
        int have = Math.min(tickCount, WINDOW) - 1;
        if (have < 20) return "measuring...";
        int n = Math.min(ticks, have);
        long newest = tickNanos[(tickCount - 1) % WINDOW], oldest = tickNanos[(tickCount - 1 - n) % WINDOW];
        // Also count the time since the last tick, so a frozen server shows a falling TPS.
        double seconds = (Math.max(newest, System.nanoTime() - 50_000_000L) - oldest) / 1e9;
        return String.format("%.1f", Math.min(20.0, n / seconds)) + (n < ticks ? " (" + n + " ticks so far)" : "");
    }

    // ---- settings -------------------------------------------------------------------------

    private static void settings(MinecraftServer server, List<String> out) {
        String s = "Settings";
        add(out, s, "Server type", server.isDedicatedServer() ? "dedicated server" : "singleplayer / LAN");
        add(out, s, "Players", server.getPlayerCount() + " / " + server.getMaxPlayers());
        add(out, s, "View distance", server.getPlayerList().getViewDistance() + " chunks");
        add(out, s, "Simulation distance", server.getPlayerList().getSimulationDistance() + " chunks");
        add(out, s, "Network compression threshold", server.getCompressionThreshold());
        add(out, s, "Difficulty", server.getWorldData().getDifficulty().getKey());
        if (server instanceof DedicatedServer dedicated) {
            DedicatedServerProperties p = dedicated.getProperties();
            add(out, s, "max-tick-time", p.maxTickTime + " ms");
            add(out, s, "sync-chunk-writes", p.syncChunkWrites);
            add(out, s, "entity-broadcast-range-percentage", p.entityBroadcastRangePercentage);
        }
        add(out, s, "Java", System.getProperty("java.version") + " (" + System.getProperty("java.vm.name") + ")");
        List<String> flags = new ArrayList<>();
        for (String arg : ManagementFactory.getRuntimeMXBean().getInputArguments())
            if (arg.startsWith("-X")) flags.add(arg); // memory and GC flags only; -D values can hold paths or secrets
        add(out, s, "JVM flags", flags.isEmpty() ? "(defaults)" : String.join(" ", flags));
        List<String> gcs = new ArrayList<>();
        for (var gc : ManagementFactory.getGarbageCollectorMXBeans()) gcs.add(gc.getName());
        add(out, s, "Garbage collectors", String.join(", ", gcs));
        add(out, s, "Mods", ModList.get().size());
    }

    // ---- world ----------------------------------------------------------------------------

    private static void world(MinecraftServer server, List<String> out) {
        String s = "World";
        ServerLevel overworld = server.overworld();
        double border = overworld.getWorldBorder().getSize();
        add(out, s, "World border", border >= 5.9e7 ? "none (vanilla maximum)" : String.format("%.0f blocks wide", border));
        int chunks = 0, entities = 0;
        for (ServerLevel level : server.getAllLevels()) {
            chunks += level.getChunkSource().getLoadedChunksCount();
            for (var ignored : level.getAllEntities()) entities++;
        }
        add(out, s, "Loaded chunks (all dimensions)", chunks);
        add(out, s, "Entities (all dimensions)", entities);
        long now = System.nanoTime();
        if (regionCheckedAt == 0 || now - regionCheckedAt > 60_000_000_000L) {
            regionCheckedAt = now;
            Path region = server.getWorldPath(LevelResource.ROOT).resolve("region");
            CompletableFuture.runAsync(() -> regionFiles = countRegions(region));
        }
        add(out, s, "Overworld on disk", regionFiles);
    }

    private static String countRegions(Path region) {
        try (Stream<Path> files = Files.list(region)) {
            long count = 0, bytes = 0;
            for (Path f : (Iterable<Path>) files::iterator) {
                if (!f.getFileName().toString().endsWith(".mca")) continue;
                count++;
                bytes += Files.size(f);
            }
            return count + " region files (" + mib(bytes) + ", each holds up to 32x32 chunks)";
        } catch (IOException | RuntimeException e) {
            return "unknown";
        }
    }

    // ---- kestrel --------------------------------------------------------------------------

    private static void kestrel(List<String> out) {
        String s = "Kestrel on the server";
        add(out, s, "Version", ModList.get().getModContainerById(KestrelCommon.MODID)
                .map(m -> m.getModInfo().getVersion().toString()).orElse("?"));
        add(out, s, "Parallel worldgen", onOff(KestrelConfig.PARALLEL_WORLDGEN.get())
                + (threads() > 0 ? ", " + threads() + " threads" : "")
                + ", features " + onOff(KestrelConfig.PARALLEL_FEATURES.get()));
        add(out, s, "Chunks loading at once", ParallelWorldgen.chunkLoads);
        add(out, s, "Far-mob AI throttle", onOff(KestrelConfig.AI_THROTTLE.get()));
        add(out, s, "Structure fixes", "fast layouts " + onOff(KestrelConfig.FAST_STRUCTURE_LAYOUTS.get())
                + ", upgrade cache " + onOff(KestrelConfig.STRUCTURE_UPGRADE_CACHE.get()));
    }

    private static int threads() {
        return ParallelWorldgen.threads;
    }

    private static String onOff(boolean b) {
        return b ? "on" : "off";
    }

    private static String pct(double fraction) {
        return String.format("%.0f%%", fraction * 100);
    }

    private static String mib(long bytes) {
        return bytes >= 10L << 30 ? String.format("%.1f GiB", bytes / (double) (1L << 30)) : (bytes >> 20) + " MiB";
    }
}
