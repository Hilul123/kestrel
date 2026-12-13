package dev.kestrel.neoforge;

import dev.kestrel.core.load.HotModClassLoader;
import dev.kestrel.core.profile.CallTree;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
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
        return wrap(bus, thread, meters, null);
    }

    /**
     * Same, and also records every call into {@code tree} as event, mod, listener (nested when
     * a listener fires another event). The tree is only touched on {@code thread}.
     */
    public static synchronized Map<EventListener, EventListener> wrap(IEventBus bus, Thread thread, Function<String, Meter> meters,
            CallTree tree) {
        if (busy) return null;
        long t0 = System.nanoTime();
        Map<String, String> moduleToMod = moduleToMod();
        Map<EventListener, Class<?>> eventTypes = eventTypes(bus);
        Map<EventListener, EventListener> swaps = ListenerGuard.replace(bus, (owner, l) -> {
            if (ListenerGuard.isGuard(l)) return null;
            Class<?> c = ownerClass(owner);
            if (c.getClassLoader() instanceof HotModClassLoader) return null;
            String id = modOf(c, moduleToMod);
            if (id == null || id.equals(KestrelCommon.MODID)) return null;
            Meter meter = meters.apply(id);
            // the readable name needs reflection on the owner class: only for listeners that really run, on first call
            String[] label = new String[1];
            Object[] node = new Object[3];
            Class<?> eventType = tree == null ? null : eventTypes.get(l);
            return WrappingListener.wrap(l, (inner, event) -> {
                if (Thread.currentThread() != thread) {
                    inner.invoke(event);
                    return;
                }
                if (tree != null && label[0] == null) label[0] = label(owner, l, eventType);
                long start = meter.start();
                if (tree != null) tree.enter3(node, eventName(event), id, label[0]);
                try {
                    inner.invoke(event);
                } finally {
                    if (tree != null) tree.exit();
                    meter.stop(start);
                }
            });
        });
        busy = true;
        KestrelCommon.LOG.info("Kestrel: timing {} event listeners (set up in {} ms)", swaps.size(), (System.nanoTime() - t0) / 1_000_000);
        Map<EventListener, EventListener> back = new IdentityHashMap<>();
        swaps.forEach((original, timed) -> back.put(timed, original));
        return back;
    }

    /** Optional finer event names (the client adds the render stage); null means the class name only. */
    public static volatile Function<net.neoforged.bus.api.Event, String> detailedName;

    static String eventName(net.neoforged.bus.api.Event event) {
        Function<net.neoforged.bus.api.Event, String> d = detailedName;
        if (d != null) {
            String n = d.apply(event);
            if (n != null) return n;
        }
        return EVENT_NAMES.get(event.getClass());
    }

    /** "RenderGuiLayerEvent.Post" for net.neoforged...RenderGuiLayerEvent$Post. */
    static final ClassValue<String> EVENT_NAMES = new ClassValue<>() {
        @Override
        protected String computeValue(Class<?> type) {
            String n = type.getName();
            return n.substring(n.lastIndexOf('.') + 1).replace('$', '.');
        }
    };

    /** Which event type each listener was registered for (from the bus's per-event lists). */
    private static Map<EventListener, Class<?>> eventTypes(IEventBus bus) {
        Map<EventListener, Class<?>> out = new IdentityHashMap<>();
        try {
            Object lockHelper = Reflect.get(bus.getClass(), bus, "listenerLists");
            Map<?, ?> lists = (Map<?, ?>) Reflect.call(lockHelper.getClass(), lockHelper, "getReadMap", new Class<?>[0]);
            lists.forEach((type, listenerList) -> {
                List<ArrayList<EventListener>> priorities = Reflect.get(listenerList.getClass(), listenerList, "priorities");
                for (ArrayList<EventListener> phase : priorities)
                    for (EventListener l : phase) out.putIfAbsent(l, (Class<?>) type);
            });
        } catch (RuntimeException e) {
            KestrelCommon.LOG.debug("Kestrel: couldn't read listener event types", e);
        }
        return out;
    }

    /**
     * A readable listener name. {@code @SubscribeEvent} listeners are generated classes, so the
     * method is found on the owner by its event type; lambdas show the class that made them.
     */
    static String label(Object owner, EventListener l, Class<?> eventType) {
        Class<?> c = ownerClass(owner);
        if (owner instanceof Method m) return c.getName() + "." + m.getName();
        String cls = c.getName();
        int lambda = cls.indexOf("$$Lambda");
        if (lambda >= 0) return cls.substring(0, lambda) + " (lambda)";
        if (eventType != null) {
            boolean statics = owner instanceof Class<?>;
            List<String> names = new ArrayList<>();
            try {
                for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass())
                    for (Method m : k.getDeclaredMethods())
                        if (m.isAnnotationPresent(SubscribeEvent.class) && Modifier.isStatic(m.getModifiers()) == statics
                                && m.getParameterCount() == 1 && m.getParameterTypes()[0] == eventType && !names.contains(m.getName()))
                            names.add(m.getName());
            } catch (Throwable ignored) {
                // a class that can't be inspected: fall back to the class name
            }
            if (!names.isEmpty()) return cls + "." + String.join("/", names);
        }
        return cls;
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
