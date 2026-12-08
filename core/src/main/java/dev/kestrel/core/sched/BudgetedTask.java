package dev.kestrel.core.sched;

/**
 * A piece of main-thread work that can be split across several ticks.
 * Each call to {@link #step()} should do a small slice and return quickly.
 */
@FunctionalInterface
public interface BudgetedTask {
    /** @return true when the task is finished */
    boolean step() throws Exception;

    static BudgetedTask once(ThrowingRunnable r) {
        return () -> { r.run(); return true; };
    }

    @FunctionalInterface
    interface ThrowingRunnable { void run() throws Exception; }
}
