package dev.kestrel.core.cli;

import dev.kestrel.core.classify.Classification;
import dev.kestrel.core.classify.HotLoadClassifier;
import dev.kestrel.core.classify.HotLoadTier;
import dev.kestrel.core.metadata.ModJarScanner;
import dev.kestrel.core.sched.WorkerPool;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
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
        for (Classification c : results) {
            if (c.tier() != HotLoadTier.RESTART) continue;
            if (!c.jar().mixinConfigs().isEmpty()) mixin++;
            else if (!c.jar().accessTransformers().isEmpty() && !c.jar().hasCoremods() && c.jar().loaderServices().isEmpty()
                    && !c.jar().isLibrary()) atOnly++;
            else other++;
        }
        System.out.println();
        System.out.printf("%d jars: %d live (in world), %d from title screen, %d need restart%s%n", jars.size(),
                counts.getOrDefault(HotLoadTier.LIVE, 0), counts.getOrDefault(HotLoadTier.MAIN_MENU, 0),
                counts.getOrDefault(HotLoadTier.RESTART, 0), errors.isEmpty() ? "" : ", " + errors.size() + " unreadable");
        System.out.printf("restart causes: %d use Mixins, %d only access transformers, %d other%n", mixin, atOnly, other);
    }
}
