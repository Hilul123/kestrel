package dev.kestrel.neoforge.server;

import dev.kestrel.neoforge.KestrelCommon;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Removes every file Kestrel created. Kestrel is switched off first so nothing writes new files,
 * and the files go when the game or server shuts down (some may still be open until then).
 * <ul>
 *   <li>{@link Mode#DATA}: caches, reports, backups, the access file. The config stays, set to
 *       "off", so Kestrel stays switched off if its jar is left in the mods folder.</li>
 *   <li>{@link Mode#UNINSTALL}: also the config files. Remove the jar before the next start, or
 *       Kestrel creates fresh (switched-on) configs.</li>
 * </ul>
 */
public final class Cleanup {
    private Cleanup() {}

    public enum Mode { DATA, UNINSTALL }

    private static volatile Mode scheduled;

    /** What would be deleted, with sizes in bytes (only paths that exist). */
    public static Map<Path, Long> targets(Mode mode) {
        Path game = FMLPaths.GAMEDIR.get(), config = FMLPaths.CONFIGDIR.get();
        List<Path> paths = new ArrayList<>(List.of(
                game.resolve(".kestrel"),             // caches (JEI, structures), hot-load scratch, start marker
                game.resolve("kestrel-reports"),      // profiles and flamegraphs
                config.resolve("kestrel-backups"),    // settings backups
                config.resolve("kestrel-access.json")));
        if (mode == Mode.UNINSTALL) paths.add(config.resolve("kestrel-common.toml"));
        Map<Path, Long> out = new LinkedHashMap<>();
        for (Path p : paths) if (Files.exists(p)) out.put(p, size(p));
        return out;
    }

    public static String describe(Mode mode) {
        Map<Path, Long> t = targets(mode);
        Path game = FMLPaths.GAMEDIR.get();
        StringBuilder sb = new StringBuilder();
        long total = 0;
        for (Map.Entry<Path, Long> e : t.entrySet()) {
            sb.append("\n  ").append(game.relativize(e.getKey())).append("  (").append(human(e.getValue())).append(")");
            total += e.getValue();
        }
        if (t.isEmpty()) sb.append("\n  (nothing; Kestrel has no files here)");
        else sb.append("\n  total ").append(human(total));
        if (mode == Mode.DATA) sb.append("\nconfig/kestrel-common.toml stays, set to enabled = false.");
        return sb.toString();
    }

    public static Mode scheduled() {
        return scheduled;
    }

    /** Switches Kestrel off now and deletes its files when the JVM shuts down. */
    public static synchronized void schedule(Mode mode) {
        try {
            KestrelConfig.MASTER.set(false);
            KestrelConfig.MASTER.save();
            ServerFixes.configChanged();
        } catch (RuntimeException e) {
            KestrelCommon.LOG.warn("Kestrel: couldn't switch off before cleanup", e);
        }
        if (scheduled == null)
            Runtime.getRuntime().addShutdownHook(new Thread(Cleanup::run, "kestrel-cleanup"));
        scheduled = mode;
        KestrelCommon.LOG.info("Kestrel: switched off; its files will be deleted on shutdown ({})", mode);
    }

    public static synchronized void cancel() {
        scheduled = null; // the hook stays registered but does nothing
    }

    private static void run() {
        Mode mode = scheduled;
        if (mode == null) return;
        for (Path p : targets(mode).keySet()) {
            try {
                delete(p);
                System.out.println("[Kestrel] cleanup: deleted " + p);
            } catch (IOException e) {
                System.out.println("[Kestrel] cleanup: couldn't delete " + p + ": " + e);
            }
        }
    }

    private static void delete(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            Files.deleteIfExists(root);
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.deleteIfExists(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static long size(Path p) {
        if (!Files.isDirectory(p)) {
            try {
                return Files.size(p);
            } catch (IOException e) {
                return 0;
            }
        }
        AtomicLong total = new AtomicLong();
        try {
            Files.walkFileTree(p, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    total.addAndGet(attrs.size());
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // partial size
        }
        return total.get();
    }

    public static String human(long bytes) {
        if (bytes >= 1L << 30) return String.format("%.1f GiB", bytes / (double) (1L << 30));
        if (bytes >= 1L << 20) return String.format("%.1f MiB", bytes / (double) (1L << 20));
        return Math.max(1, (bytes + 1023) >> 10) + " KiB";
    }
}
