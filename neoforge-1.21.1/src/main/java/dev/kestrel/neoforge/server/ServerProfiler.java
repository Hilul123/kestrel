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
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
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
    private static final Map<String, LongAdder> blockEntities = new ConcurrentHashMap<>();
    private static final Map<String, LongAdder> entities = new ConcurrentHashMap<>();
    private static final Map<String, LongAdder> events = new ConcurrentHashMap<>();
    private static final Map<EntityType<?>, String> entityMods = new IdentityHashMap<>();
    private static Map<EventListener, EventListener> undo;
    private static CommandSourceStack requester;
    private static long ticks, targetTicks, tickNanos, tickStart, startNanos;
    /** Entity tick nesting (passengers): start times by depth. */
    private static final long[] entityStarts = new long[64];
    private static int entityDepth;

    public static void register(IEventBus gameBus) {
        gameBus.addListener(RegisterCommandsEvent.class, e -> registerCommand(e.getDispatcher()));
        gameBus.addListener(ServerTickEvent.Pre.class, e -> onTickStart());
        gameBus.addListener(ServerTickEvent.Post.class, e -> onTickEnd(e.getServer()));
        gameBus.addListener(ServerStoppingEvent.class, e -> {
            if (active) finish(e.getServer());
        });
    }

    /** Hot path guard for the mixins: true only during a session, on the server thread. */
    public static boolean active() {
        return active && Thread.currentThread() == serverThread;
    }

    public static void blockEntity(String type, long nanos) {
        int colon = type.indexOf(':');
        String mod = colon > 0 ? type.substring(0, colon) : "minecraft";
        blockEntities.computeIfAbsent(mod, k -> new LongAdder()).add(nanos);
    }

    public static void entityStart() {
        if (entityDepth < entityStarts.length) entityStarts[entityDepth] = System.nanoTime();
        entityDepth++;
    }

    public static void entityEnd(EntityType<?> type) {
        if (entityDepth == 0) return;
        entityDepth--;
        if (entityDepth >= entityStarts.length) return;
        long nanos = System.nanoTime() - entityStarts[entityDepth];
        String mod = entityMods.computeIfAbsent(type, t -> EntityType.getKey(t).getNamespace());
        entities.computeIfAbsent(mod, k -> new LongAdder()).add(nanos);
    }

    private static void registerCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("kestrel")
                .requires(s -> s.hasPermission(2))
                .then(Commands.literal("profile")
                        .executes(ctx -> start(ctx.getSource(), 30))
                        .then(Commands.argument("seconds", IntegerArgumentType.integer(5, 600))
                                .executes(ctx -> start(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "seconds"))))
                        .then(Commands.literal("stop").executes(ctx -> {
                            if (!active) {
                                ctx.getSource().sendFailure(Component.literal("Kestrel: no profile is running."));
                                return 0;
                            }
                            requester = ctx.getSource();
                            finish(ctx.getSource().getServer());
                            return 1;
                        }))));
    }

    private static int start(CommandSourceStack source, int seconds) {
        if (active) {
            source.sendFailure(Component.literal("Kestrel: a profile is already running; use /kestrel profile stop."));
            return 0;
        }
        MinecraftServer server = source.getServer();
        serverThread = server.getRunningThread();
        blockEntities.clear();
        entities.clear();
        events.clear();
        entityDepth = 0;
        undo = BusTimer.wrap(net.neoforged.neoforge.common.NeoForge.EVENT_BUS, serverThread,
                mod -> events.computeIfAbsent(mod, k -> new LongAdder()));
        ticks = 0;
        tickNanos = 0;
        tickStart = 0;
        targetTicks = seconds * 20L;
        startNanos = System.nanoTime();
        requester = source;
        active = true;
        source.sendSuccess(() -> Component.literal("Kestrel: profiling the server for " + seconds + " s"
                + (undo == null ? " (event listeners not included: the client profiler is running)" : "") + "..."), true);
        return 1;
    }

    private static void onTickStart() {
        if (!active) return;
        tickStart = System.nanoTime();
        entityDepth = 0;
    }

    private static void onTickEnd(MinecraftServer server) {
        if (!active || tickStart == 0) return;
        tickNanos += System.nanoTime() - tickStart;
        ticks++;
        if (ticks >= targetTicks) finish(server);
    }

    private static void finish(MinecraftServer server) {
        active = false;
        long wall = System.nanoTime() - startNanos;
        BusTimer.unwrap(net.neoforged.neoforge.common.NeoForge.EVENT_BUS, undo);
        undo = null;
        TickReport report = new TickReport(ticks, tickNanos, wall);
        blockEntities.forEach((mod, n) -> report.add(Category.BLOCK_ENTITIES, mod, n.sum()));
        entities.forEach((mod, n) -> report.add(Category.ENTITIES, mod, n.sum()));
        events.forEach((mod, n) -> report.add(Category.EVENTS, mod, n.sum()));

        List<String> top = report.lines(10);
        Path file = write(report.lines(0));
        CommandSourceStack to = requester;
        requester = null;
        for (String line : top) {
            KestrelCommon.LOG.info("Kestrel profile: {}", line);
            if (to != null) to.sendSuccess(() -> Component.literal(line), false);
        }
        if (to != null && file != null)
            to.sendSuccess(() -> Component.literal("Full list: " + FMLPaths.GAMEDIR.get().relativize(file)), false);
    }

    private static Path write(List<String> lines) {
        try {
            Path dir = FMLPaths.GAMEDIR.get().resolve("kestrel-reports");
            Files.createDirectories(dir);
            Path file = dir.resolve("tick-profile-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".txt");
            Files.write(file, lines);
            return file;
        } catch (IOException e) {
            KestrelCommon.LOG.warn("Kestrel: couldn't write the profile report", e);
            return null;
        }
    }
}
