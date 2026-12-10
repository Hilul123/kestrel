package dev.kestrel.neoforge.server;

import dev.kestrel.core.profile.WorldgenReport;
import dev.kestrel.core.profile.WorldgenReport.Kind;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.Structure;

import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Times world generation on the worker threads while {@code /kestrel profile} runs: each
 * generation step, placed feature and structure. Thread-safe; a single flag check otherwise.
 */
public final class WorldgenProfiler {
    private WorldgenProfiler() {}

    private static volatile boolean active;
    /** Per kind: key -> {nanos, calls}. */
    private static final Map<Kind, Map<String, LongAdder[]>> stats = new EnumMap<>(Kind.class);

    static {
        for (Kind k : Kind.values()) stats.put(k, new ConcurrentHashMap<>());
    }

    /** Implemented by the feature and structure mixins: the registry name, looked up once per object. */
    public interface Named {
        String kestrel$name();
    }

    /** Start times by nesting depth, per worker thread. */
    private static final ThreadLocal<long[]> starts = ThreadLocal.withInitial(() -> new long[33]);

    /** Busy time of the serial generation queue and of the light thread (one thread each). */
    private static final LongAdder queueNanos = new LongAdder(), lightNanos = new LongAdder();
    private static final ThreadLocal<long[]> queueStart = ThreadLocal.withInitial(() -> new long[1]);
    private static volatile long lightStartNanos;

    public static void queueStart() {
        queueStart.get()[0] = System.nanoTime();
    }

    public static void queueEnd() {
        long s = queueStart.get()[0];
        if (s != 0) queueNanos.add(System.nanoTime() - s);
        queueStart.get()[0] = 0;
    }

    public static void lightStart() {
        lightStartNanos = System.nanoTime();
    }

    public static void lightEnd() {
        long s = lightStartNanos;
        if (s != 0) lightNanos.add(System.nanoTime() - s);
        lightStartNanos = 0;
    }

    static long queueNanos() {
        return queueNanos.sum();
    }

    static long lightNanos() {
        return lightNanos.sum();
    }

    private static volatile boolean busyActive;

    public static boolean active() {
        return active;
    }

    /** Only the cheap busy-time hooks (generation queue, light thread). */
    public static boolean busyActive() {
        return busyActive;
    }

    static void start(boolean lite) {
        stats.values().forEach(Map::clear);
        queueNanos.reset();
        lightNanos.reset();
        busyActive = true;
        active = !lite;
    }

    static WorldgenReport stop(long newChunks) {
        active = false;
        busyActive = false;
        WorldgenReport report = new WorldgenReport(newChunks);
        stats.forEach((kind, byKey) -> byKey.forEach((key, v) -> report.add(kind, key, v[0].sum(), v[1].sum())));
        return report;
    }

    /** Call at the start of a timed piece; pair with {@link #end}. */
    public static void begin() {
        long[] s = starts.get();
        int d = (int) s[32];
        if (d >= 32) d = 0; // an exception skipped an end: start over
        s[d] = System.nanoTime();
        s[32] = d + 1;
    }

    public static void end(Kind kind, String key) {
        long[] s = starts.get();
        int d = (int) s[32];
        if (d <= 0) return;
        d--;
        s[32] = d;
        long nanos = System.nanoTime() - s[d];
        Map<String, LongAdder[]> byKey = stats.get(kind);
        LongAdder[] v = byKey.get(key);
        if (v == null) v = byKey.computeIfAbsent(key, k -> new LongAdder[]{new LongAdder(), new LongAdder()});
        v[0].add(nanos);
        v[1].increment();
    }

    public static String featureKey(PlacedFeature feature) {
        return key(Registries.PLACED_FEATURE, feature);
    }

    public static String structureKey(Structure structure) {
        return key(Registries.STRUCTURE, structure);
    }

    private static <T> String key(ResourceKey<? extends Registry<T>> registry, T value) {
        try {
            var server = ServerLifecycleHooks.getCurrentServer();
            RegistryAccess access = server == null ? null : server.registryAccess();
            if (access == null) throw new IllegalStateException();
            ResourceLocation id = access.registry(registry).map(r -> r.getKey(value)).orElse(null);
            if (id != null) return id.toString();
        } catch (RuntimeException ignored) {
            // not registered or no server
            // fall through
        }
        String cls = value.getClass().getName();
        return "unregistered " + cls.substring(cls.lastIndexOf('.') + 1);
    }
}
