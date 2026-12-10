package dev.kestrel.neoforge;

import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Report layout: one folder per measurement run, grouped by day.
 * <pre>
 * kestrel-reports/
 *   index.html                                  all runs, newest first, with links
 *   2026-12-09/
 *     19-16-24 client listeners/listeners.html, listeners.txt, listeners.folded.txt
 *     19-14-55 server profile/profile.txt, listeners.html, ...
 *     19-20-02 chunks/chunks.txt
 * </pre>
 */
public final class ReportDirs {
    private ReportDirs() {}

    public static Path root() {
        return FMLPaths.GAMEDIR.get().resolve("kestrel-reports");
    }

    /** Creates {@code kestrel-reports/<date>/<time> <type>/}. */
    public static Path newRun(String type) throws IOException {
        LocalDateTime now = LocalDateTime.now();
        Path day = root().resolve(now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")));
        String time = now.format(DateTimeFormatter.ofPattern("HH-mm-ss"));
        Path dir = day.resolve(time + " " + type);
        for (int i = 2; Files.exists(dir); i++) dir = day.resolve(time + " " + type + " (" + i + ")");
        Files.createDirectories(dir);
        return dir;
    }

    /** Rewrites {@code kestrel-reports/index.html}. Never throws. */
    public static void writeIndex() {
        try {
            Path root = root();
            if (!Files.isDirectory(root)) return;
            StringBuilder rows = new StringBuilder();
            for (Path day : sortedDirs(root)) {
                List<Path> runs = sortedDirs(day);
                if (runs.isEmpty()) continue;
                rows.append("<h2>").append(esc(day.getFileName().toString())).append("</h2>\n<ul>\n");
                for (Path run : runs) {
                    rows.append("<li><b>").append(esc(run.getFileName().toString())).append("</b>");
                    List<Path> files;
                    try (Stream<Path> s = Files.list(run)) {
                        files = s.filter(Files::isRegularFile).sorted().toList();
                    }
                    for (Path f : files) {
                        String rel = root.relativize(f).toString().replace('\\', '/');
                        rows.append(" &middot; <a href=\"").append(esc(urlPath(rel))).append("\">")
                                .append(esc(f.getFileName().toString())).append("</a>");
                    }
                    rows.append("</li>\n");
                }
                rows.append("</ul>\n");
            }
            String page = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Kestrel reports</title>"
                    + "<style>body{font:14px system-ui,sans-serif;margin:24px;background:#16181d;color:#ddd}"
                    + "a{color:#7fb8ff}h2{margin:18px 0 4px;font-size:16px}li{margin:3px 0}</style></head><body>"
                    + "<h1>Kestrel reports</h1><p>One folder per run, newest first. "
                    + "listeners.html = interactive flamegraph, *.txt = text summary, *.folded.txt = for speedscope.app.</p>\n"
                    + rows + "</body></html>\n";
            Files.writeString(root.resolve("index.html"), page, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            KestrelCommon.LOG.debug("Kestrel: couldn't write the report index", e);
        }
    }

    private static List<Path> sortedDirs(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            List<Path> out = new ArrayList<>(s.filter(Files::isDirectory).toList());
            out.sort(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed());
            return out;
        }
    }

    private static String urlPath(String rel) {
        StringBuilder b = new StringBuilder();
        for (String part : rel.split("/")) {
            if (b.length() > 0) b.append('/');
            b.append(java.net.URLEncoder.encode(part, StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return b.toString();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
