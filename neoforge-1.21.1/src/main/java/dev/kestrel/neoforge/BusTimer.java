package dev.kestrel.neoforge;

import dev.kestrel.core.load.HotModClassLoader;
import net.neoforged.bus.api.EventListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;

/**
 * Times every startup mod's game-bus listeners for a measuring session, then puts the originals
 * back. Only calls on {@code thread} are counted: in singleplayer the client and the built-in
 * server share one bus. Only one session (client or server) can wrap the bus at a time.
 */
public final class BusTimer {
    private BusTimer() {}

    private static boolean busy;

    /** Times one listener call: {@code start} before it, {@code stop} with its result after it. */
    public interface Meter {
        long start();

        void stop(long started);

        /** Plain inclusive timing into an adder. */
        static Meter of(LongAdder adder) {
            return new Meter() {
                public long start() {
                    return System.nanoTime();
                }

                public void stop(long started) {
                    adder.add(System.nanoTime() - started);
                }
            };
        }
    }

    /** Wraps the listeners; returns what {@link #unwrap} needs, or null if another session is running. Bus thread only. */
    public static synchronized Map<EventListener, EventListener> wrap(IEventBus bus, Thread thread, Function<String, Meter> meters) {
        if (busy) return null;
        Map<String, String> moduleToMod = moduleToMod();
        Map<EventListener, EventListener> swaps = ListenerGuard.replace(bus, (owner, l) -> {
            if (ListenerGuard.isGuard(l)) return null;
            Class<?> c = ownerClass(owner);
            if (c.getClassLoader() instanceof HotModClassLoader) return null;
            String id = modOf(c, moduleToMod);
            if (id == null || id.equals(KestrelCommon.MODID)) return null;
            Meter meter = meters.apply(id);
            return WrappingListener.wrap(l, (inner, event) -> {
                if (Thread.currentThread() != thread) {
                    inner.invoke(event);
                    return;
                }
                long start = meter.start();
                try {
                    inner.invoke(event);
                } finally {
                    meter.stop(start);
                }
            });
        });
        busy = true;
        Map<EventListener, EventListener> back = new IdentityHashMap<>();
        swaps.forEach((original, timed) -> back.put(timed, original));
        return back;
    }

    public static synchronized void unwrap(IEventBus bus, Map<EventListener, EventListener> undo) {
        if (undo == null) return;
        try {
            ListenerGuard.swap(bus, undo);
        } finally {
            busy = false;
        }
    }

    static Class<?> ownerClass(Object owner) {
        if (owner instanceof Class<?> c) return c;
        if (owner instanceof Method m) return m.getDeclaringClass();
        return owner.getClass();
    }

    static String modOf(Class<?> c, Map<String, String> moduleToMod) {
        Module module = c.getModule();
        if (!module.isNamed()) return null;
        return moduleToMod.getOrDefault(module.getName(), module.getName());
    }

    /** Module name of each mod file to its first mod id. */
    static Map<String, String> moduleToMod() {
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
