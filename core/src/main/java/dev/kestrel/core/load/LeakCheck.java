package dev.kestrel.core.load;

import java.lang.ref.WeakReference;

/** Best-effort check that an unloaded mod's class loader has been collected. */
public final class LeakCheck {
    private LeakCheck() {}

    /** Requests GC a few times; returns true if the loader went away. */
    public static boolean collected(WeakReference<ClassLoader> ref, int attempts) {
        for (int i = 0; i < attempts && ref.get() != null; i++) {
            System.gc();
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return ref.get() == null;
    }
}
