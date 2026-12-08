package dev.kestrel.core.sched;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns ever-growing per-key nanosecond totals into a smoothed "milliseconds per second" figure,
 * for the main-thread time view. Fed from one thread (the screen's tick).
 */
public final class RateTracker {
    public record Rate(String key, double msPerSecond, double peakMsPerSecond) {}

    private final double smoothing;
    private final Map<String, Long> lastTotals = new HashMap<>();
    private final Map<String, Double> smoothed = new HashMap<>();
    private final Map<String, Double> peaks = new HashMap<>();
    private long lastSample = Long.MIN_VALUE;

    /** @param smoothing weight of the newest sample, 0 &lt; smoothing &lt;= 1 (1 = no smoothing). */
    public RateTracker(double smoothing) {
        if (!(smoothing > 0 && smoothing <= 1)) throw new IllegalArgumentException("smoothing");
        this.smoothing = smoothing;
    }

    public void sample(Map<String, Long> totals, long nowNanos) {
        if (lastSample != Long.MIN_VALUE && nowNanos > lastSample) {
            double seconds = (nowNanos - lastSample) / 1e9;
            for (var e : totals.entrySet()) {
                long before = lastTotals.getOrDefault(e.getKey(), 0L);
                double rate = Math.max(0, e.getValue() - before) / 1e6 / seconds;
                Double old = smoothed.get(e.getKey());
                double next = old == null ? rate : old + smoothing * (rate - old);
                smoothed.put(e.getKey(), next);
                peaks.merge(e.getKey(), rate, Math::max);
            }
        }
        lastTotals.clear();
        lastTotals.putAll(totals);
        lastSample = nowNanos;
    }

    /** Highest first. */
    public List<Rate> rates() {
        return smoothed.entrySet().stream()
                .map(e -> new Rate(e.getKey(), e.getValue(), peaks.getOrDefault(e.getKey(), 0.0)))
                .sorted((a, b) -> Double.compare(b.msPerSecond(), a.msPerSecond()))
                .toList();
    }

    public void reset() {
        lastTotals.clear();
        smoothed.clear();
        peaks.clear();
        lastSample = Long.MIN_VALUE;
    }
}
