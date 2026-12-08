package dev.kestrel.core.watch;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Notices jars being added, replaced or removed in the mods folder. A jar is only reported
 * once its size and timestamp have stayed the same across two scans, so a download or copy
 * that is still in progress is never picked up half-written.
 *
 * <p>Polling one folder every half second costs next to nothing and behaves the same on
 * every OS and file system, unlike WatchService.
 */
public final class ModsDirectoryWatcher {

    public enum Kind { ADDED, CHANGED, REMOVED }

    public record Change(Kind kind, Path jar) {}

    private record Stamp(long size, long modified) {}

    private final Path dir;
    private Map<Path, Stamp> reported = new HashMap<>();
    private Map<Path, Stamp> lastSeen = new HashMap<>();

    public ModsDirectoryWatcher(Path dir) { this.dir = dir; }

    /** Records the current contents as the baseline (the mods loaded at startup). */
    public void baseline() throws IOException {
        reported = list();
        lastSeen = new HashMap<>(reported);
    }

    /** Compares the folder with the last scan and returns changes that have settled. */
    public synchronized List<Change> scanOnce() throws IOException {
        Map<Path, Stamp> now = list();
        List<Change> changes = new ArrayList<>();
        Set<Path> all = new HashSet<>(reported.keySet());
        all.addAll(now.keySet());
        for (Path p : all) {
            Stamp before = reported.get(p);
            Stamp current = now.get(p);
            if (current == null) {
                changes.add(new Change(Kind.REMOVED, p));
                reported.remove(p);
            } else if (!current.equals(before) && current.equals(lastSeen.get(p))) {
                changes.add(new Change(before == null ? Kind.ADDED : Kind.CHANGED, p));
                reported.put(p, current);
            }
        }
        lastSeen = now;
        changes.sort((a, b) -> a.jar().compareTo(b.jar()));
        return changes;
    }

    public ScheduledFuture<?> start(ScheduledExecutorService scheduler, long periodMillis, Consumer<List<Change>> sink) {
        return scheduler.scheduleWithFixedDelay(() -> {
            try {
                List<Change> c = scanOnce();
                if (!c.isEmpty()) sink.accept(c);
            } catch (IOException ignored) {
                // Folder briefly unavailable (e.g. being renamed); try again next tick.
            }
        }, periodMillis, periodMillis, TimeUnit.MILLISECONDS);
    }

    private Map<Path, Stamp> list() throws IOException {
        Map<Path, Stamp> out = new HashMap<>();
        if (!Files.isDirectory(dir)) return out;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.jar")) {
            for (Path p : ds) {
                try {
                    BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class);
                    if (a.isRegularFile()) out.put(p, new Stamp(a.size(), a.lastModifiedTime().toMillis()));
                } catch (IOException vanished) {
                    // deleted between listing and stat
                }
            }
        }
        return out;
    }
}
