package dev.kestrel.neoforge;

import net.neoforged.bus.ConsumerEventHandler;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventListener;
import net.neoforged.bus.api.IEventBus;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * Wraps every game-bus listener that belongs to a hot-loaded mod so an exception in it
 * switches that mod's listeners off instead of crashing the game. A startup mod that throws
 * still crashes the game as usual; only hot-loaded code is guarded.
 *
 * <p>The event bus has no API for this, so the listener objects are swapped in its internal
 * tables (net.neoforged.bus is an open module).
 */
final class ListenerGuard {
    private ListenerGuard() {}

    /** Per-mod switch shared by all of that mod's wrapped listeners. */
    static final class Fuse {
        final String modId;
        final LongAdder nanos;
        volatile boolean blown;
        private final Consumer<Throwable> onBlow;

        Fuse(String modId, Consumer<Throwable> onBlow) {
            this.modId = modId;
            this.nanos = Profiler.meter(modId);
            this.onBlow = onBlow;
        }

        void blow(Throwable t) {
            if (blown) return;
            blown = true;
            onBlow.accept(t);
        }
    }

    private record Guarded(EventListener inner, Fuse fuse) implements Consumer<Event> {
        @Override
        public void accept(Event event) {
            if (fuse.blown) return;
            long start = System.nanoTime();
            try {
                inner.invoke(event);
            } catch (Throwable t) {
                fuse.blow(t);
            } finally {
                fuse.nanos.add(System.nanoTime() - start);
            }
        }
    }

    /** Our replacement handlers, so a listener is never wrapped twice. */
    private static final Set<EventListener> WRAPPED = Collections.newSetFromMap(Collections.synchronizedMap(new IdentityHashMap<>()));

    /** Wraps any not-yet-guarded listener on {@code bus} whose code lives in {@code hot}. Game thread only. */
    static int guard(IEventBus bus, ClassLoader hot, Fuse fuse) {
        return replace(bus, (owner, l) -> {
            if (ownerLoader(owner) != hot || WRAPPED.contains(l)) return null;
            EventListener replacement = new ConsumerEventHandler(new Guarded(l, fuse));
            WRAPPED.add(replacement);
            return replacement;
        }).size();
    }

    /**
     * Replaces listeners on {@code bus}: {@code wrapper} gets each listener with its owner (the
     * registered class, object or lambda) and returns a replacement, or null to keep it.
     * Returns original to replacement. Game thread only.
     */
    static Map<EventListener, EventListener> replace(IEventBus bus, BiFunction<Object, EventListener, EventListener> wrapper) {
        Map<Object, List<EventListener>> byOwner = Reflect.getByType(bus.getClass(), bus, ConcurrentHashMap.class);
        Map<EventListener, EventListener> swaps = new IdentityHashMap<>();
        for (var entry : byOwner.entrySet()) {
            List<EventListener> list = entry.getValue();
            synchronized (list) {
                for (EventListener l : list) {
                    EventListener r = wrapper.apply(entry.getKey(), l);
                    if (r != null) swaps.put(l, r);
                }
            }
        }
        swap(bus, swaps);
        return swaps;
    }

    /** Puts {@code to} wherever {@code from} is registered, in the owner table and the dispatch lists. */
    static void swap(IEventBus bus, Map<EventListener, EventListener> fromTo) {
        if (fromTo.isEmpty()) return;
        Map<Object, List<EventListener>> byOwner = Reflect.getByType(bus.getClass(), bus, ConcurrentHashMap.class);
        for (List<EventListener> list : byOwner.values()) {
            synchronized (list) {
                for (int i = 0; i < list.size(); i++) {
                    EventListener r = fromTo.get(list.get(i));
                    if (r != null) list.set(i, r);
                }
            }
        }
        Object lockHelper = Reflect.get(bus.getClass(), bus, "listenerLists");
        Map<?, ?> lists = (Map<?, ?>) Reflect.call(lockHelper.getClass(), lockHelper, "getReadMap", new Class<?>[0]);
        for (Object listenerList : lists.values()) {
            Class<?> llc = listenerList.getClass();
            List<ArrayList<EventListener>> priorities = Reflect.get(llc, listenerList, "priorities");
            Semaphore lock = Reflect.get(llc, listenerList, "writeLock");
            boolean changed = false;
            lock.acquireUninterruptibly();
            try {
                for (ArrayList<EventListener> phase : priorities) {
                    for (int i = 0; i < phase.size(); i++) {
                        EventListener r = fromTo.get(phase.get(i));
                        if (r != null) {
                            phase.set(i, r);
                            changed = true;
                        }
                    }
                }
            } finally {
                lock.release();
            }
            if (changed) Reflect.call(llc, listenerList, "forceRebuild", new Class<?>[0]);
        }
    }

    static boolean isGuard(EventListener l) {
        return WRAPPED.contains(l);
    }

    static ClassLoader ownerLoader(Object key) {
        if (key instanceof Class<?> c) return c.getClassLoader();
        if (key instanceof Method m) return m.getDeclaringClass().getClassLoader();
        return key.getClass().getClassLoader();
    }
}
