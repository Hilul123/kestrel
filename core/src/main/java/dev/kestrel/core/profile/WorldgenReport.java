package dev.kestrel.core.profile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * World generation cost, which runs on background threads: per generation step, per mod and per
 * feature or structure, shown as milliseconds of worker time per new chunk.
 */
public final class WorldgenReport {
    public enum Kind {
        STEP("step"), FEATURE("feature"), STRUCTURE_LAYOUT("structure layout"), STRUCTURE_PLACE("structure placing");

        public final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    public record Entry(Kind kind, String key, long nanos, long calls) {
        public String mod() {
            int colon = key.indexOf(':');
            return colon > 0 ? key.substring(0, colon) : "minecraft";
        }
    }

    private final Map<String, Entry> entries = new HashMap<>();
    private final long newChunks;

    public WorldgenReport(long newChunks) {
        this.newChunks = newChunks;
    }

    public WorldgenReport add(Kind kind, String key, long nanos, long calls) {
        if (nanos <= 0) return this;
        entries.merge(kind.name() + " " + key, new Entry(kind, key, nanos, calls),
                (a, b) -> new Entry(kind, key, a.nanos + b.nanos, a.calls + b.calls));
        return this;
    }

    private double perChunk(long nanos) {
        return nanos / 1e6 / Math.max(1, newChunks);
    }

    /** Mods by feature + structure time, highest first: mod -> nanos. */
    public List<Map.Entry<String, Long>> mods() {
        Map<String, Long> byMod = new HashMap<>();
        for (Entry e : entries.values()) if (e.kind != Kind.STEP) byMod.merge(e.mod(), e.nanos, Long::sum);
        List<Map.Entry<String, Long>> out = new ArrayList<>(byMod.entrySet());
        out.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        return out;
    }

    public List<String> lines(int limit) {
        List<String> out = new ArrayList<>();
        if (entries.isEmpty()) return out;
        out.add(String.format(Locale.ROOT, "World generation (background threads), %d new chunks; ms of worker time per new chunk:", newChunks));
        out.add("  Steps (noise only partly measured, it runs async):");
        entries.values().stream().filter(e -> e.kind == Kind.STEP)
                .sorted((a, b) -> Long.compare(b.nanos, a.nanos))
                .forEach(e -> out.add(String.format(Locale.ROOT, "    %-28s %8.2f ms", e.key, perChunk(e.nanos))));
        out.add("  Mods (features + structures):");
        List<Map.Entry<String, Long>> mods = mods();
        int n = limit <= 0 ? mods.size() : Math.min(limit, mods.size());
        for (int i = 0; i < n; i++)
            out.add(String.format(Locale.ROOT, "  %2d. %-26s %8.2f ms", i + 1, mods.get(i).getKey(), perChunk(mods.get(i).getValue())));
        out.add("  Costliest features and structures:");
        List<Entry> top = entries.values().stream().filter(e -> e.kind != Kind.STEP)
                .sorted((a, b) -> Long.compare(b.nanos, a.nanos)).toList();
        int m = limit <= 0 ? top.size() : Math.min(limit, top.size());
        for (int i = 0; i < m; i++) {
            Entry e = top.get(i);
            out.add(String.format(Locale.ROOT, "  %2d. %-17s %-50s %8.2f ms  %6.1f us each", i + 1, e.kind.label, e.key,
                    perChunk(e.nanos), e.nanos / 1e3 / Math.max(1, e.calls)));
        }
        return out;
    }
}
