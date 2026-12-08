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
        volatile boolean blown;
        private final Consumer<Throwable> onBlow;

        Fuse(String modId, Consumer<Throwable> onBlow) {
            this.modId = modId;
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
            try {
                inner.invoke(event);
            } catch (Throwable t) {
                fuse.blow(t);
            }
        }
    }

    /** Our replacement handlers, so a listener is never wrapped twice. */
    private static final Set<EventListener> WRAPPED = Collections.newSetFromMap(Collections.synchronizedMap(new IdentityHashMap<>()));

    /** Wraps any not-yet-guarded listener on {@code bus} whose code lives in {@code hot}. Game thread only. */
    static int guard(IEventBus bus, ClassLoader hot, Fuse fuse) {
        Map<Object, List<EventListener>> byOwner = Reflect.getByType(bus.getClass(), bus, ConcurrentHashMap.class);
        Map<EventListener, EventListener> swaps = new IdentityHashMap<>();
        for (var entry : byOwner.entrySet()) {
            if (ownerLoader(entry.getKey()) != hot) continue;
            List<EventListener> list = entry.getValue();
            synchronized (list) {
                for (int i = 0; i < list.size(); i++) {
                    EventListener l = list.get(i);
                    if (WRAPPED.contains(l)) continue;
                    EventListener replacement = new ConsumerEventHandler(new Guarded(l, fuse));
                    WRAPPED.add(replacement);
                    swaps.put(l, replacement);
                    list.set(i, replacement);
                }
            }
        }
        if (swaps.isEmpty()) return 0;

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
                        EventListener r = swaps.get(phase.get(i));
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
        return swaps.size();
    }

    static ClassLoader ownerLoader(Object key) {
        if (key instanceof Class<?> c) return c.getClassLoader();
        if (key instanceof Method m) return m.getDeclaringClass().getClassLoader();
        return key.getClass().getClassLoader();
    }
}
