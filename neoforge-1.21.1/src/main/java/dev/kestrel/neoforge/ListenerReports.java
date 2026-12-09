package dev.kestrel.neoforge;

import dev.kestrel.core.profile.CallTree;
import dev.kestrel.core.profile.FlameExport;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Writes a listener profile to {@code kestrel-reports/}: {@code listeners-<side>-<time>.html}
 * (interactive flamegraph, opens in any browser, no internet needed), {@code .txt} (summary,
 * easy to paste) and {@code .folded.txt} (folded stacks for speedscope.app or flamegraph.pl).
 */
public final class ListenerReports {
    private ListenerReports() {}

    /** Returns the .html file, or null if writing failed. */
    public static Path write(CallTree tree, double seconds, String side) {
        try {
            Path dir = FMLPaths.GAMEDIR.get().resolve("kestrel-reports");
            Files.createDirectories(dir);
            String base = "listeners-" + side + "-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
            String title = "Kestrel listener profile: " + side;
            String sub = String.format(Locale.ROOT, "%.0f s on the %s thread, %s", seconds, side,
                    LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
            Path html = dir.resolve(base + ".html");
            Files.writeString(html, FlameExport.html(title, sub, tree, seconds), StandardCharsets.UTF_8);
            Files.write(dir.resolve(base + ".txt"), FlameExport.summary(title + " (" + sub + ")", tree, seconds, 150), StandardCharsets.UTF_8);
            Files.write(dir.resolve(base + ".folded.txt"), FlameExport.folded(tree), StandardCharsets.UTF_8);
            return html;
        } catch (IOException | RuntimeException e) {
            KestrelCommon.LOG.warn("Kestrel: couldn't write the listener profile", e);
            return null;
        }
    }

    public static List<String> topLines(CallTree tree, double seconds, int limit) {
        List<String> all = FlameExport.summary("", tree, seconds, limit);
        return all.subList(Math.min(all.size(), 1), all.size());
    }
}
