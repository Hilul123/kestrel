package dev.kestrel.neoforge.server;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.*;

/**
 * Predictive chunk loading. For players moving fast (flying, elytra, riding), Kestrel looks where they will
 * be in the next seconds and asks for the chunks that will come into view there, before the player's own
 * view reaches them. The tickets load chunks only to "full" (level 33): nothing in them ticks, exactly like
 * the border chunks vanilla keeps anyway. Generation itself is unchanged; it just starts earlier. Tickets
 * expire on their own after a few seconds; by then the player's own view holds the chunks or they unload.
 */
public final class ChunkPrediction {
    private ChunkPrediction() {}

    private static final int LIFESPAN_TICKS = 300; // 15 s
    static final TicketType<ChunkPos> TICKET = TicketType.create("kestrel_predict", Comparator.comparingLong(ChunkPos::toLong), LIFESPAN_TICKS);

    static volatile boolean enabled = true;
    static volatile int seconds = 4, maxPending = 16;
    static volatile double minSpeed = 0.35; // blocks per tick

    private static final Map<UUID, double[]> HISTORY = new HashMap<>(); // ring of last 10 positions: x0,z0,x1,z1,...
    private static final Map<UUID, Integer> HISTORY_POS = new HashMap<>();
    private static final int HIST = 10;
    /** Chunks Kestrel asked for and that aren't loaded yet, per dimension. */
    private static final Map<ServerLevel, Map<Long, Long>> PENDING = new HashMap<>();

    // stats for /kestrel profile and /kestrel predict
    static long requested, arrivedEarly, expired;

    public static void register(IEventBus gameBus) {
        gameBus.addListener(RegisterCommandsEvent.class, e -> registerCommand(e.getDispatcher()));
        gameBus.addListener(ServerTickEvent.Post.class, e -> tick(e.getServer()));
        gameBus.addListener(ServerStoppedEvent.class, e -> {
            HISTORY.clear();
            HISTORY_POS.clear();
            PENDING.clear();
        });
    }

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.on(KestrelConfig.PREDICT);
            seconds = KestrelConfig.PREDICT_SECONDS.get();
            maxPending = KestrelConfig.PREDICT_MAX_PENDING.get();
            minSpeed = KestrelConfig.PREDICT_MIN_SPEED.get();
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }

    static void resetStats() {
        requested = arrivedEarly = expired = 0;
    }

    static String statsLine() {
        return String.format(Locale.ROOT, "predictive chunk loading: %s; %d chunks asked for ahead of fast players, %d of them loaded, %d expired unloaded",
                enabled ? "on (" + seconds + " s ahead)" : "off", requested, arrivedEarly, expired);
    }

    private static void tick(MinecraftServer server) {
        if (!enabled) {
            if (!PENDING.isEmpty()) PENDING.clear();
            return;
        }
        long now = server.getTickCount();
        // record positions every tick (cheap), predict every 5 ticks
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            double[] h = HISTORY.computeIfAbsent(p.getUUID(), k -> new double[HIST * 2 + 1]);
            int i = HISTORY_POS.merge(p.getUUID(), 1, Integer::sum);
            int slot = (i % HIST) * 2;
            h[slot] = p.getX();
            h[slot + 1] = p.getZ();
            h[HIST * 2] = Math.min(HIST, h[HIST * 2] + 1);
        }
        if (now % 5 != 0 || FrameGuard.guarded()) return;
        prune(server, now);
        int budget = maxPending - pendingCount();
        if (budget <= 0) return;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (budget <= 0) break;
            double[] h = HISTORY.get(p.getUUID());
            Integer i = HISTORY_POS.get(p.getUUID());
            if (h == null || i == null || h[HIST * 2] < HIST) continue;
            int newest = (i % HIST) * 2, oldest = ((i + 1) % HIST) * 2;
            double vx = (h[newest] - h[oldest]) / (HIST - 1), vz = (h[newest + 1] - h[oldest + 1]) / (HIST - 1);
            double speed = Math.sqrt(vx * vx + vz * vz);
            if (speed < minSpeed || speed > 20) continue; // standing/walking, or a teleport
            budget -= predict(p, vx, vz, budget, now);
        }
    }

    private static int predict(ServerPlayer p, double vx, double vz, int budget, long now) {
        ServerLevel level = p.serverLevel();
        ServerChunkCache cache = level.getChunkSource();
        int serverView = level.getServer().getPlayerList().getViewDistance();
        int view = Math.max(2, Math.min(p.requestedViewDistance(), serverView));
        ChunkPos here = p.chunkPosition();
        Map<Long, Long> pending = PENDING.computeIfAbsent(level, k -> new HashMap<>());
        List<long[]> wanted = new ArrayList<>(); // {pos, order}
        Set<Long> seen = new HashSet<>();
        for (int t = 1; t <= seconds; t++) {
            int cx = (int) Math.floor((p.getX() + vx * 20 * t) / 16), cz = (int) Math.floor((p.getZ() + vz * 20 * t) / 16);
            for (int dx = -view; dx <= view; dx++) {
                for (int dz = -view; dz <= view; dz++) {
                    if (dx * dx + dz * dz > view * view) continue; // vanilla's round view
                    int x = cx + dx, z = cz + dz;
                    int hx = x - here.x, hz = z - here.z;
                    if (hx * hx + hz * hz <= view * view) continue; // already in the player's own view
                    long key = ChunkPos.asLong(x, z);
                    if (!seen.add(key) || pending.containsKey(key)) continue;
                    if (!level.getWorldBorder().isWithinBounds(new ChunkPos(x, z))) continue;
                    if (cache.getChunkNow(x, z) != null) continue; // already loaded
                    wanted.add(new long[]{key, t * 10_000L + dx * dx + dz * dz});
                }
            }
        }
        wanted.sort(Comparator.comparingLong(a -> a[1]));
        int added = 0;
        for (long[] w : wanted) {
            if (added >= budget) break;
            ChunkPos pos = new ChunkPos(w[0]);
            cache.addRegionTicket(TICKET, pos, 0, pos);
            pending.put(w[0], now);
            requested++;
            added++;
        }
        return added;
    }

    private static void prune(MinecraftServer server, long now) {
        for (var it = PENDING.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            ServerLevel level = e.getKey();
            ServerChunkCache cache = level.getChunkSource();
            for (var jt = e.getValue().entrySet().iterator(); jt.hasNext(); ) {
                var c = jt.next();
                long key = c.getKey();
                if (cache.getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key)) != null) {
                    arrivedEarly++;
                    jt.remove();
                } else if (now - c.getValue() > LIFESPAN_TICKS) {
                    expired++;
                    jt.remove();
                }
            }
            if (e.getValue().isEmpty()) it.remove();
        }
    }

    private static int pendingCount() {
        int n = 0;
        for (var m : PENDING.values()) n += m.size();
        return n;
    }

    private static void registerCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("kestrel")
                .then(Commands.literal("predict").requires(Access::profiler)
                        .executes(ctx -> {
                            ctx.getSource().sendSuccess(() -> Component.literal("Kestrel: " + statsLine() + ", " + pendingCount() + " waiting now"), false);
                            return 1;
                        })));
    }
}
