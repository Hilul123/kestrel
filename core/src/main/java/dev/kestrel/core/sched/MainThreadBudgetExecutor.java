package dev.kestrel.core.sched;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

/**
 * Runs work that must happen on the game thread (touching game state, GL uploads) in small
 * slices, at most {@code budgetNanos} per call to {@link #runSlice()}. The game bridge calls
 * runSlice() once per client tick, so hot-loading a mod spreads over several frames instead
 * of freezing one.
 *
 * <p>Submission is thread-safe; {@link #runSlice()} must only be called from the game thread.
 */
public final class MainThreadBudgetExecutor {
    private record Entry(BudgetedTask task, CompletableFuture<Void> done) {}

    private final Deque<Entry> queue = new ArrayDeque<>();
    private final LongSupplier clock;
    private volatile long budgetNanos;

    public MainThreadBudgetExecutor(long budgetNanos) { this(budgetNanos, System::nanoTime); }

    public MainThreadBudgetExecutor(long budgetNanos, LongSupplier clock) {
        this.budgetNanos = budgetNanos;
        this.clock = clock;
    }

    public void setBudgetNanos(long budgetNanos) { this.budgetNanos = budgetNanos; }

    public CompletableFuture<Void> submit(BudgetedTask task) {
        CompletableFuture<Void> f = new CompletableFuture<>();
        synchronized (queue) { queue.addLast(new Entry(task, f)); }
        return f;
    }

    public boolean isIdle() {
        synchronized (queue) { return queue.isEmpty(); }
    }

    /**
     * Runs queued tasks until the budget is used up. Always makes at least one step of
     * progress so a too-small budget cannot stall the queue.
     *
     * @return number of steps run
     */
    public int runSlice() {
        long start = clock.getAsLong();
        int steps = 0;
        while (true) {
            Entry e;
            synchronized (queue) { e = queue.peekFirst(); }
            if (e == null) return steps;
            if (steps > 0 && clock.getAsLong() - start >= budgetNanos) return steps;
            steps++;
            boolean finished;
            try {
                finished = e.task().step();
            } catch (Throwable t) {
                synchronized (queue) { queue.pollFirst(); }
                e.done().completeExceptionally(t);
                continue;
            }
            if (finished) {
                synchronized (queue) { queue.pollFirst(); }
                e.done().complete(null);
            }
        }
    }
}
