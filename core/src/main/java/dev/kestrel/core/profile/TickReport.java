package dev.kestrel.core.profile;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns per-mod server tick timings into a readable report: for each mod, how many
 * milliseconds of each tick its machines, entities and event code took on average.
 */
public final class TickReport {
    public enum Category {
        BLOCK_ENTITIES("machines"), ENTITIES("entities"), EVENTS("events");

        public final String label;

        Category(String label) {
            this.label = label;
        }
    }

    public record Row(String mod, Map<Category, Double> msPerTick, double totalMsPerTick, double percentOfTick) {}

    private final Map<String, EnumMap<Category, Long>> nanos = new HashMap<>();
    private final long ticks;
    private final long tickNanos;
    private final long wallNanos;

    /**
     * @param ticks     server ticks measured
     * @param tickNanos total time spent inside those ticks
     * @param wallNanos real time the session lasted
     */
    public TickReport(long ticks, long tickNanos, long wallNanos) {
        this.ticks = Math.max(1, ticks);
        this.tickNanos = tickNanos;
        this.wallNanos = wallNanos;
    }

    public TickReport add(Category category, String mod, long nanos) {
        if (nanos <= 0) return this;
        this.nanos.computeIfAbsent(mod, k -> new EnumMap<>(Category.class)).merge(category, nanos, Long::sum);
        return this;
    }

    public double msPerTick() {
        return tickNanos / 1e6 / ticks;
    }

    /** Ticks per second the server actually ran (20 is full speed). */
    public double tps() {
        return wallNanos <= 0 ? 0 : Math.min(20.0, ticks / (wallNanos / 1e9));
    }

    /** Time in ticks that no measured mod accounts for (world, chunks, vanilla, unmeasured mod code). */
    public double otherMsPerTick() {
        double measured = rows().stream().mapToDouble(Row::totalMsPerTick).sum();
        return Math.max(0, msPerTick() - measured);
    }

    /** Highest total first. */
    public List<Row> rows() {
        List<Row> out = new ArrayList<>();
        double tickMs = msPerTick();
        nanos.forEach((mod, byCat) -> {
            Map<Category, Double> ms = new EnumMap<>(Category.class);
            double total = 0;
            for (var e : byCat.entrySet()) {
                double v = e.getValue() / 1e6 / ticks;
                ms.put(e.getKey(), v);
                total += v;
            }
            out.add(new Row(mod, ms, total, tickMs <= 0 ? 0 : 100 * total / tickMs));
        });
        out.sort((a, b) -> Double.compare(b.totalMsPerTick(), a.totalMsPerTick()));
        return out;
    }

    /** Plain-text report, {@code limit} mods at most (0 = all). */
    public List<String> lines(int limit) {
        List<String> out = new ArrayList<>();
        out.add(String.format(Locale.ROOT, "%d ticks, %.1f TPS, %.2f ms per tick (50 ms = limit for 20 TPS)",
                ticks, tps(), msPerTick()));
        List<Row> rows = rows();
        int n = limit <= 0 ? rows.size() : Math.min(limit, rows.size());
        for (int i = 0; i < n; i++) {
            Row r = rows.get(i);
            StringBuilder parts = new StringBuilder();
            for (Category c : Category.values()) {
                Double v = r.msPerTick().get(c);
                if (v != null && v >= 0.005) {
                    if (!parts.isEmpty()) parts.append(", ");
                    parts.append(String.format(Locale.ROOT, "%s %.2f", c.label, v));
                }
            }
            out.add(String.format(Locale.ROOT, "%2d. %-24s %6.2f ms  %5.1f%%  (%s)", i + 1, r.mod(), r.totalMsPerTick(),
                    r.percentOfTick(), parts));
        }
        out.add(String.format(Locale.ROOT, "    %-24s %6.2f ms  (world, chunks, vanilla and code not measured per mod)",
                "everything else", otherMsPerTick()));
        return out;
    }
}
