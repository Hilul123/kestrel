package dev.kestrel.neoforge.server;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Where entity (mob) time goes, during {@code /kestrel profile}: AI parts (goals, target goals,
 * sensing, navigation, brain, controls), movement and collisions, pushing, fluid checks, item
 * merging, and the cost of each AI goal class. Off (one flag check) when no profile runs.
 * Times are inclusive: "path search" happens inside goals and navigation.
 */
public final class EntityParts {
    private EntityParts() {}

    public enum Part {
        GOALS("AI goals (choosing + running)"),
        TARGET_GOALS("target goals (finding something to attack)"),
        SENSING("sensing (line-of-sight checks)"),
        NAVIGATION("navigation (following paths)"),
        PATH_SEARCH("  of which: path search (new paths)"),
        BRAIN("brain AI (villagers, piglins, wardens, axolotls...)"),
        CONTROLS("move/look/jump controls"),
        TRAVEL("movement (all of travel, incl. friction/speed events)"),
        COLLIDE("  of which: collision shapes (blocks, entities, border)"),
        INSIDE_BLOCKS("  of which: touching blocks (cactus, portals, pressure plates...)"),
        PUSH("pushing other entities (crowding)"),
        FLUIDS("water/lava checks"),
        ITEM_MERGE("item entities merging"),
        XP_MERGE("XP orbs merging");

        final String label;

        Part(String label) {
            this.label = label;
        }
    }

    private static volatile boolean active;
    private static volatile Thread thread;
    private static final EnumMap<Part, long[]> parts = new EnumMap<>(Part.class);
    private static final Map<Class<?>, long[]> goals = new HashMap<>();

    public static boolean on() {
        return active && Thread.currentThread() == thread;
    }

    public static void add(Part part, long nanos) {
        long[] a = parts.computeIfAbsent(part, p -> new long[2]);
        a[0] += nanos;
        a[1]++;
    }

    public static void goal(Class<?> goal, long nanos) {
        long[] a = goals.computeIfAbsent(goal, g -> new long[2]);
        a[0] += nanos;
        a[1]++;
    }

    static void start(Thread serverThread) {
        parts.clear();
        goals.clear();
        thread = serverThread;
        active = true;
    }

    static List<String> stop(double seconds, long ticks) {
        active = false;
        List<String> out = new ArrayList<>();
        out.add("entity time by part (inclusive, ms/s; calls per tick):");
        for (Part p : Part.values()) {
            long[] a = parts.get(p);
            if (a == null) continue;
            out.add(String.format(Locale.ROOT, "  %-50s %7.2f ms/s  %7.0f calls/tick", p.label, a[0] / 1e6 / seconds, a[1] / (double) Math.max(1, ticks)));
        }
        List<Map.Entry<Class<?>, long[]>> sorted = new ArrayList<>(goals.entrySet());
        sorted.sort((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0]));
        if (!sorted.isEmpty()) out.add("most expensive AI goals (checks + running, ms/s; calls per tick):");
        for (int i = 0; i < Math.min(20, sorted.size()); i++) {
            Class<?> c = sorted.get(i).getKey();
            long[] a = sorted.get(i).getValue();
            out.add(String.format(Locale.ROOT, "  %-60s %7.2f ms/s  %7.0f calls/tick  %5.1f us/call", name(c), a[0] / 1e6 / seconds,
                    a[1] / (double) Math.max(1, ticks), a[0] / 1e3 / Math.max(1, a[1])));
        }
        return out;
    }

    /** "TemptGoal (minecraft)" style names; anonymous/inner classes keep their outer class. */
    private static String name(Class<?> c) {
        String n = c.getName();
        String simple = n.substring(n.lastIndexOf('.') + 1);
        String pkg = c.getPackageName();
        String owner = pkg.startsWith("net.minecraft") ? "minecraft" : pkg.split("\\.").length > 1 ? pkg.split("\\.")[1] : pkg;
        return simple + " (" + owner + ")";
    }
}
