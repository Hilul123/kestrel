package dev.kestrel.neoforge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * "Restart game": saves and leaves the world, closes Minecraft and has Prism Launcher start the same
 * instance again, so a replaced mod jar (a new Kestrel build) is loaded. A small helper process waits
 * until this game has exited, then runs {@code prismlauncher --launch <instance>}, which hands the
 * request to the running Prism window (or starts Prism). Other launchers have no such command.
 */
final class RestartGame {
    private RestartGame() {}

    private static @Nullable Plan cached;
    private static boolean probed;

    record Plan(List<String> launchCommand, String instance) {}

    /** How to relaunch, or null if this game wasn't started by Prism Launcher. */
    static @Nullable Plan plan() {
        if (probed) return cached;
        probed = true;
        try {
            String instance = instanceId();
            String prism = prismExecutable();
            if (instance != null && prism != null) {
                List<String> cmd = new ArrayList<>();
                if (prism.startsWith("flatpak:")) {
                    cmd.addAll(List.of("flatpak", "run", prism.substring("flatpak:".length())));
                } else {
                    cmd.add(prism);
                }
                cmd.addAll(List.of("--launch", instance));
                cached = new Plan(cmd, instance);
            }
        } catch (RuntimeException e) {
            KestrelMod.LOG.warn("Kestrel: can't work out how to restart the game", e);
        }
        return cached;
    }

    private static @Nullable String instanceId() {
        String env = System.getenv("INST_ID");
        if (env != null && !env.isBlank()) return env;
        Path game = FMLPaths.GAMEDIR.get().toAbsolutePath();
        String name = game.getFileName().toString();
        if ((name.equals("minecraft") || name.equals(".minecraft")) && game.getParent() != null
                && game.getParent().getParent() != null && game.getParent().getParent().getFileName().toString().equals("instances"))
            return game.getParent().getFileName().toString();
        return null;
    }

    private static @Nullable String prismExecutable() {
        String flatpak = System.getenv("FLATPAK_ID");
        if (flatpak != null && flatpak.toLowerCase(Locale.ROOT).contains("prism")) {
            // Inside Prism's flatpak sandbox the launcher binary is on PATH; outside, flatpak run.
            String inside = onPath("prismlauncher");
            return inside != null ? inside : "flatpak:" + flatpak;
        }
        // Prism starts the game, so it is usually our parent process.
        Optional<ProcessHandle> parent = ProcessHandle.current().parent();
        if (parent.isPresent()) {
            Optional<String> cmd = parent.get().info().command();
            if (cmd.isPresent() && cmd.get().toLowerCase(Locale.ROOT).contains("prism") && Files.isExecutable(Path.of(cmd.get())))
                return cmd.get();
        }
        String appImage = System.getenv("APPIMAGE");
        if (appImage != null && appImage.toLowerCase(Locale.ROOT).contains("prism")) return appImage;
        for (String name : List.of("prismlauncher", "PrismLauncher", "prismlauncher.exe")) {
            String p = onPath(name);
            if (p != null) return p;
        }
        return null;
    }

    private static @Nullable String onPath(String name) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(File.pathSeparator)) {
            Path p = Path.of(dir, name);
            if (Files.isExecutable(p)) return p.toString();
        }
        return null;
    }

    /** The confirm screen; on yes, saves, quits and relaunches. */
    static Screen confirm(Screen parent) {
        Plan plan = plan();
        Minecraft mc = Minecraft.getInstance();
        return new ConfirmScreen(yes -> {
            if (yes && plan != null) restart(mc, plan);
            else mc.setScreen(parent);
        }, Component.literal("Restart Minecraft?"),
                Component.literal(mc.level != null
                        ? "Saves and leaves the world, closes the game and starts instance '" + plan.instance() + "' again in Prism Launcher."
                        : "Closes the game and starts instance '" + plan.instance() + "' again in Prism Launcher."));
    }

    private static void restart(Minecraft mc, Plan plan) {
        long pid = ProcessHandle.current().pid();
        try {
            startHelper(pid, plan.launchCommand());
        } catch (Exception e) {
            KestrelMod.LOG.error("Kestrel: couldn't start the restart helper; not closing the game", e);
            mc.setScreen(new GenericMessageScreen(Component.literal("Restart failed: " + e.getMessage())));
            return;
        }
        KestrelMod.LOG.info("Kestrel: restarting via {}", plan.launchCommand());
        // Same as "Save and Quit to Title", then close the game.
        if (mc.level != null) {
            boolean local = mc.isLocalServer();
            mc.level.disconnect();
            if (local) mc.disconnect(new GenericMessageScreen(Component.translatable("menu.savingLevel")));
            else mc.disconnect();
        }
        mc.stop();
    }

    /** Waits for this game process to end, then runs the launch command, detached from the game. */
    private static void startHelper(long pid, List<String> launch) throws Exception {
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
        ProcessBuilder pb;
        if (windows) {
            StringBuilder args = new StringBuilder();
            for (int i = 1; i < launch.size(); i++) args.append(i == 1 ? "" : ",").append('\'').append(launch.get(i).replace("'", "''")).append('\'');
            String ps = "try { Wait-Process -Id " + pid + " -ErrorAction SilentlyContinue } catch {}; Start-Sleep -Seconds 2; "
                    + "Start-Process -FilePath '" + launch.get(0).replace("'", "''") + "' -ArgumentList " + args;
            pb = new ProcessBuilder("powershell", "-NoProfile", "-WindowStyle", "Hidden", "-Command", ps);
        } else {
            StringBuilder cmd = new StringBuilder();
            for (String part : launch) cmd.append(' ').append('\'').append(part.replace("'", "'\\''")).append('\'');
            String sh = "while kill -0 " + pid + " 2>/dev/null; do sleep 0.5; done; sleep 2;" + cmd;
            pb = Files.isExecutable(Path.of("/usr/bin/setsid")) || Files.isExecutable(Path.of("/bin/setsid"))
                    ? new ProcessBuilder("setsid", "sh", "-c", sh)
                    : new ProcessBuilder("sh", "-c", sh);
        }
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.redirectInput(ProcessBuilder.Redirect.from(new File(windows ? "NUL" : "/dev/null")));
        pb.start();
    }
}
