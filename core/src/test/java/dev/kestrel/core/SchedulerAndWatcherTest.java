package dev.kestrel.core;

import dev.kestrel.core.sched.BudgetedTask;
import dev.kestrel.core.sched.MainThreadBudgetExecutor;
import dev.kestrel.core.watch.ModsDirectoryWatcher;
import dev.kestrel.core.watch.ModsDirectoryWatcher.Change;
import dev.kestrel.core.watch.ModsDirectoryWatcher.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SchedulerAndWatcherTest {
    @TempDir Path dir;

    @Test
    void budgetSplitsWorkAcrossTicks() {
        AtomicLong now = new AtomicLong();
        MainThreadBudgetExecutor ex = new MainThreadBudgetExecutor(3, now::get);
        AtomicInteger work = new AtomicInteger();
        // Each step "costs" 1ns of fake time; 10 steps total.
        CompletableFuture<Void> f = ex.submit(() -> { now.incrementAndGet(); return work.incrementAndGet() == 10; });
        assertEquals(3, ex.runSlice());
        assertFalse(f.isDone());
        int ticks = 1;
        while (!f.isDone()) { ex.runSlice(); ticks++; }
        assertEquals(4, ticks);
        assertTrue(ex.isIdle());
    }

    @Test
    void zeroBudgetStillMakesProgressAndFailuresAreReported() {
        MainThreadBudgetExecutor ex = new MainThreadBudgetExecutor(0);
        CompletableFuture<Void> bad = ex.submit(BudgetedTask.once(() -> { throw new IllegalStateException("boom"); }));
        CompletableFuture<Void> good = ex.submit(BudgetedTask.once(() -> {}));
        ex.runSlice();
        assertTrue(bad.isCompletedExceptionally());
        assertFalse(good.isDone());
        ex.runSlice();
        assertTrue(good.isDone());
    }

    @Test
    void watcherWaitsForJarsToSettle() throws Exception {
        ModsDirectoryWatcher w = new ModsDirectoryWatcher(dir);
        Path existing = Files.writeString(dir.resolve("startup.jar"), "x");
        w.baseline();
        assertEquals(List.of(), w.scanOnce());

        Path jar = dir.resolve("new.jar");
        Files.writeString(jar, "partial");
        assertEquals(List.of(), w.scanOnce(), "first sighting is not reported");
        Files.writeString(jar, "partial-and-more");
        assertEquals(List.of(), w.scanOnce(), "still growing");
        assertEquals(List.of(new Change(Kind.ADDED, jar)), w.scanOnce());
        assertEquals(List.of(), w.scanOnce());

        Files.writeString(existing, "updated!!");
        Files.setLastModifiedTime(existing, FileTime.fromMillis(System.currentTimeMillis() + 5000));
        w.scanOnce();
        assertEquals(List.of(new Change(Kind.CHANGED, existing)), w.scanOnce());

        Files.delete(jar);
        assertEquals(List.of(new Change(Kind.REMOVED, jar)), w.scanOnce());
        Files.writeString(dir.resolve("notes.txt"), "ignored");
        w.scanOnce();
        assertEquals(List.of(), w.scanOnce());
    }

    @Test
    void rateTrackerReportsMillisecondsPerSecond() {
        var t = new dev.kestrel.core.sched.RateTracker(1.0);
        t.sample(java.util.Map.of("a", 0L, "b", 0L), 0);
        // a used 20 ms and b 5 ms of game-thread time during half a second.
        t.sample(java.util.Map.of("a", 20_000_000L, "b", 5_000_000L), 500_000_000L);
        var rates = t.rates();
        assertEquals("a", rates.get(0).key());
        assertEquals(40.0, rates.get(0).msPerSecond(), 1e-9);
        assertEquals(10.0, rates.get(1).msPerSecond(), 1e-9);

        var smooth = new dev.kestrel.core.sched.RateTracker(0.5);
        smooth.sample(java.util.Map.of("a", 0L), 0);
        smooth.sample(java.util.Map.of("a", 10_000_000L), 1_000_000_000L); // 10 ms/s
        smooth.sample(java.util.Map.of("a", 10_000_000L), 2_000_000_000L); // 0 ms/s
        assertEquals(5.0, smooth.rates().get(0).msPerSecond(), 1e-9);
        assertEquals(10.0, smooth.rates().get(0).peakMsPerSecond(), 1e-9);
    }
}
