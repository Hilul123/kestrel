package dev.kestrel.core.cli;

import dev.kestrel.core.at.AtEntry;
import dev.kestrel.core.at.AtRescueAnalyzer;
import dev.kestrel.core.classify.Classification;
import dev.kestrel.core.classify.HotLoadClassifier;
import dev.kestrel.core.classify.HotLoadTier;
import dev.kestrel.core.metadata.ModJarInfo;
import dev.kestrel.core.metadata.ModJarScanner;
import dev.kestrel.core.sched.WorkerPool;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.stream.Stream;

/**
 * {@code kestrel-inspect <mods folder>}: reports how late each jar in an existing NeoForge
 * mods folder could be loaded by Kestrel, and why.
 */
public final class Inspect {
    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            System.err.println("usage: kestrel-inspect <path to mods folder or jar>");
            System.exit(2);
        }
        Path target = Path.of(args[0]);
        List<Path> jars;
        if (Files.isDirectory(target)) {
            try (Stream<Path> s = Files.list(target)) {
                jars = s.filter(p -> p.toString().endsWith(".jar")).sorted().toList();
            }
        } else {
            jars = List.of(target);
        }

        ExecutorService pool = WorkerPool.create(Math.max(2, Runtime.getRuntime().availableProcessors()));
        ModJarScanner scanner = new ModJarScanner();
        HotLoadClassifier classifier = new HotLoadClassifier();
        List<CompletableFuture<Object>> futures = new ArrayList<>();
        for (Path jar : jars) {
            futures.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return classifier.classify(scanner.scan(jar));
                } catch (Exception e) {
                    return jar.getFileName() + ": could not read (" + e.getMessage() + ")";
                }
            }, pool));
        }

        List<Classification> results = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (var f : futures) {
            Object o = f.join();
            if (o instanceof Classification c) results.add(c);
            else errors.add((String) o);
        }
        pool.shutdown();

        results.sort(Comparator.comparing(Classification::tier).thenComparing(c -> c.jar().displayName().toLowerCase()));
        Map<HotLoadTier, Integer> counts = new EnumMap<>(HotLoadTier.class);
        for (Classification c : results) {
            counts.merge(c.tier(), 1, Integer::sum);
            System.out.printf("%-9s %-6s %s  [%s]%n", c.tier(), c.clientOnly() ? "client" : "", c.jar().displayName(),
                    c.jar().path().getFileName());
            for (String r : c.reasons()) System.out.println("            - " + r);
        }
        for (String e : errors) System.out.println("ERROR     " + e);
        int mixin = 0, atOnly = 0, other = 0;
        List<Classification> atOnlyMods = new ArrayList<>();
        for (Classification c : results) {
            if (c.tier() != HotLoadTier.RESTART) continue;
            if (!c.jar().mixinConfigs().isEmpty()) mixin++;
            else if (isAtOnly(c)) {
                atOnly++;
                atOnlyMods.add(c);
            } else other++;
        }
        atReport(results, atOnlyMods);
        System.out.println();
        System.out.printf("%d jars: %d live (in world), %d from title screen, %d need restart%s%n", jars.size(),
                counts.getOrDefault(HotLoadTier.LIVE, 0), counts.getOrDefault(HotLoadTier.MAIN_MENU, 0),
                counts.getOrDefault(HotLoadTier.RESTART, 0), errors.isEmpty() ? "" : ", " + errors.size() + " unreadable");
        System.out.printf("restart causes: %d use Mixins, %d only access transformers, %d other%n", mixin, atOnly, other);
    }

    /** Needs a restart only because of access transformers (every restart reason is the AT one). */
    private static boolean isAtOnly(Classification c) {
        ModJarInfo j = c.jar();
        return !j.accessTransformers().isEmpty() && j.mixinConfigs().isEmpty() && !j.hasCoremods()
                && j.loaderServices().isEmpty() && !j.isLibrary()
                && c.reasons().stream().filter(r -> r.contains("restart") || r.contains("access transformer"))
                        .allMatch(r -> r.contains("access transformer"));
    }

    /** Milestone 4 research: which access-transformer-only mods could be rescued by rewriting their own code. */
    private static void atReport(List<Classification> all, List<Classification> atOnly) {
        if (atOnly.isEmpty()) return;
        Map<Path, List<AtEntry>> byJar = new HashMap<>();
        for (Classification c : all) {
            if (c.jar().accessTransformers().isEmpty()) continue;
            try {
                byJar.put(c.jar().path(), AtRescueAnalyzer.entries(c.jar().path(), c.jar().accessTransformers()));
            } catch (IOException ignored) {
                // reported as unreadable elsewhere
            }
        }
        Map<AtRescueAnalyzer.Verdict, Integer> mods = new EnumMap<>(AtRescueAnalyzer.Verdict.class);
        System.out.println();
        System.out.println("Access-transformer-only mods (research, not used for loading yet):");
        for (Classification c : atOnly) {
            List<AtEntry> others = new ArrayList<>();
            byJar.forEach((jar, entries) -> { if (!jar.equals(c.jar().path())) others.addAll(entries); });
            try {
                var r = AtRescueAnalyzer.analyze(c.jar().path(), c.jar().accessTransformers(), others);
                var verdict = r.overall();
                mods.merge(verdict, 1, Integer::sum);
                String summary = switch (verdict) {
                    case UNUSED -> "rescuable: its code never uses what the AT opens";
                    case COVERED -> "rescuable: other installed mods' ATs already open everything it uses";
                    case REWRITE -> "rescuable by rewriting " + r.count(AtRescueAnalyzer.Verdict.REWRITE) + " access(es) in its own code";
                    case HARD -> "still needs restart: " + r.firstHardReason();
                };
                System.out.printf("  %-8s %s: %s%n", verdict, c.jar().displayName(), summary);
                for (var e : r.entries())
                    if (e.verdict() == AtRescueAnalyzer.Verdict.REWRITE || e.verdict() == AtRescueAnalyzer.Verdict.HARD)
                        System.out.printf("             %s %s (%s)%n", e.verdict() == AtRescueAnalyzer.Verdict.HARD ? "!" : "-", e.entry(), e.why());
            } catch (IOException e) {
                System.out.printf("  ERROR    %s: %s%n", c.jar().displayName(), e.getMessage());
            }
        }
        int rescuable = mods.getOrDefault(AtRescueAnalyzer.Verdict.UNUSED, 0) + mods.getOrDefault(AtRescueAnalyzer.Verdict.COVERED, 0)
                + mods.getOrDefault(AtRescueAnalyzer.Verdict.REWRITE, 0);
        System.out.printf("AT-only mods: %d of %d look rescuable (%d nothing to do, %d already opened by other mods, %d need rewriting), %d still need a restart%n",
                rescuable, atOnly.size(), mods.getOrDefault(AtRescueAnalyzer.Verdict.UNUSED, 0),
                mods.getOrDefault(AtRescueAnalyzer.Verdict.COVERED, 0), mods.getOrDefault(AtRescueAnalyzer.Verdict.REWRITE, 0),
                mods.getOrDefault(AtRescueAnalyzer.Verdict.HARD, 0));
        System.out.println("(NeoForge's own access transformer also opens many members, so the real number is likely higher.)");
    }
}
