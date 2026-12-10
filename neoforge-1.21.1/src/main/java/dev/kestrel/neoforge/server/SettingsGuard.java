package dev.kestrel.neoforge.server;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.kestrel.neoforge.KestrelCommon;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Safe changes to Kestrel's server settings from the game: role and limit checks ({@link Access}),
 * a backup before every change (config/kestrel-backups), undo, reset to defaults, an automatic undo
 * if TPS drops after an admin's change, and a fallback to the last good settings if the server
 * failed to start after a change.
 */
public final class SettingsGuard {
    private SettingsGuard() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS");
    private static final int KEEP_BACKUPS = 30;
    /** Settings that only take effect after a restart or world reload. */
    private static final List<String> RESTART = List.of("worldgen.threads", "worldgen.chunksAtOnce");

    record Backup(String time, String who, String change, Map<String, Object> values) {}

    private record Trial(Path backup, String who, String change, long startNanos, long endNanos, double tpsBefore, double minTps) {}

    private static Trial trial;

    public static void register(IEventBus gameBus) {
        gameBus.addListener(ServerAboutToStartEvent.class, e -> aboutToStart());
        gameBus.addListener(ServerStartedEvent.class, e -> started());
        gameBus.addListener(ServerTickEvent.Post.class, e -> {
            if (trial != null && e.getServer().getTickCount() % 20 == 0) checkTrial(e.getServer());
        });
    }

    // ---- settings as a flat map -----------------------------------------------------------

    static Map<String, ModConfigSpec.ConfigValue<?>> values() {
        Map<String, ModConfigSpec.ConfigValue<?>> out = new LinkedHashMap<>();
        walk(KestrelConfig.SPEC.getValues(), "", out);
        return out;
    }

    private static void walk(UnmodifiableConfig config, String prefix, Map<String, ModConfigSpec.ConfigValue<?>> out) {
        for (Map.Entry<String, Object> e : config.valueMap().entrySet()) {
            String path = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
            if (e.getValue() instanceof UnmodifiableConfig sub) walk(sub, path, out);
            else if (e.getValue() instanceof ModConfigSpec.ConfigValue<?> v) out.put(path, v);
        }
    }

    static Map<String, Object> current() {
        Map<String, Object> out = new LinkedHashMap<>();
        values().forEach((k, v) -> out.put(k, v.get()));
        return out;
    }

    /** Converts a parsed or JSON value to the setting's type, or throws with a readable reason. */
    private static Object convert(ModConfigSpec.ConfigValue<?> value, Object raw) {
        Object def = value.getDefault();
        String s = String.valueOf(raw).trim();
        if (def instanceof Boolean) {
            if (raw instanceof Boolean b) return b;
            if (s.equalsIgnoreCase("true") || s.equalsIgnoreCase("on")) return true;
            if (s.equalsIgnoreCase("false") || s.equalsIgnoreCase("off")) return false;
            throw new IllegalArgumentException("expected on/off");
        }
        if (def instanceof Integer) return (int) Math.round(Double.parseDouble(s));
        if (def instanceof Long) return Math.round(Double.parseDouble(s));
        if (def instanceof Double) return Double.parseDouble(s);
        if (def instanceof String) return s;
        throw new IllegalArgumentException("this setting can't be changed from the game");
    }

    private static boolean validForSpec(String path, Object v) {
        Object spec = KestrelConfig.SPEC.getSpec().get(path);
        return !(spec instanceof ModConfigSpec.ValueSpec vs) || vs.test(v);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void apply(Map<String, Object> wanted) {
        Map<String, ModConfigSpec.ConfigValue<?>> all = values();
        for (Map.Entry<String, Object> e : wanted.entrySet()) {
            ModConfigSpec.ConfigValue v = all.get(e.getKey());
            if (v == null) continue;
            try {
                Object converted = convert(v, e.getValue());
                if (validForSpec(e.getKey(), converted) && !Objects.equals(v.get(), converted)) v.set(converted);
            } catch (RuntimeException ex) {
                KestrelCommon.LOG.warn("Kestrel: skipped {} = {} while restoring settings: {}", e.getKey(), e.getValue(), ex.getMessage());
            }
        }
        KestrelConfig.AI_THROTTLE.save(); // saves the whole file
        ServerFixes.configChanged();
    }

    // ---- backups --------------------------------------------------------------------------

    static Path backupDir() {
        return FMLPaths.CONFIGDIR.get().resolve("kestrel-backups");
    }

    private static Path backup(String who, String change) {
        try {
            Path dir = backupDir();
            Files.createDirectories(dir);
            Path file = dir.resolve(LocalDateTime.now().format(STAMP) + ".json");
            Files.writeString(file, GSON.toJson(new Backup(LocalDateTime.now().toString(), who, change, current())));
            List<Path> old = list();
            for (int i = KEEP_BACKUPS; i < old.size(); i++) Files.deleteIfExists(old.get(i));
            return file;
        } catch (IOException e) {
            KestrelCommon.LOG.error("Kestrel: can't write a settings backup", e);
            return null;
        }
    }

    /** Backups, newest first (without last-good.json). */
    static List<Path> list() throws IOException {
        if (!Files.isDirectory(backupDir())) return List.of();
        try (Stream<Path> s = Files.list(backupDir())) {
            return s.filter(p -> p.getFileName().toString().matches("\\d{4}-.*\\.json"))
                    .sorted((a, b) -> b.getFileName().toString().compareTo(a.getFileName().toString())).toList();
        }
    }

    private static Backup read(Path p) throws IOException {
        return GSON.fromJson(Files.readString(p), Backup.class);
    }

    // ---- changing a setting ---------------------------------------------------------------

    /** The one way settings change from the game. Returns an error message, or null on success. */
    static String change(CommandSourceStack source, String path, String rawValue) {
        Access.Role role = Access.role(source);
        if (role.compareTo(Access.Role.ADMIN) < 0) return "you are not allowed to change Kestrel settings on this server";
        ModConfigSpec.ConfigValue<?> v = values().get(path);
        if (v == null) return "unknown setting '" + path + "' (see /kestrel config list)";
        boolean owner = role == Access.Role.OWNER;
        if (!owner && !Access.editable(path)) return "'" + path + "' can only be changed by the server owner";
        Object value;
        try {
            value = convert(v, rawValue);
        } catch (RuntimeException e) {
            return "bad value '" + rawValue + "' for " + path + ": " + e.getMessage();
        }
        if (!validForSpec(path, value)) return rawValue + " is outside the allowed range for " + path;
        double[] lim = Access.limit(path);
        if (!owner && lim != null && value instanceof Number n && (n.doubleValue() < lim[0] || n.doubleValue() > lim[1]))
            return path + " may only be set between " + fmt(lim[0]) + " and " + fmt(lim[1]) + " (limit set by the owner)";
        if (Objects.equals(v.get(), value)) return path + " is already " + value;

        String who = source.getTextName();
        String what = path + ": " + v.get() + " -> " + value;
        Path backup = backup(who, what);
        if (backup == null) return "couldn't write a backup first, so nothing was changed";
        Map<String, Object> one = new LinkedHashMap<>();
        one.put(path, value);
        apply(one);
        KestrelCommon.LOG.info("Kestrel: {} changed {}", who, what);
        notifyAdmins(source.getServer(), "Kestrel: " + who + " changed " + what
                + (RESTART.contains(path) ? " (takes effect after a restart)" : ""));

        Access.AutoRollback ar = Access.get().autoRollback;
        if (ar.enabled && (!owner || ar.alsoForOwners)) {
            long now = System.nanoTime();
            trial = new Trial(backup, who, what, now, now + ar.watchSeconds * 1_000_000_000L, ServerInfo.tpsValue(1200), ar.minTps);
            source.sendSuccess(() -> Component.literal("Watching TPS for " + ar.watchSeconds + " s; if it falls below "
                    + fmt(ar.minTps) + " the change is undone automatically."), false);
        }
        return null;
    }

    private static void checkTrial(MinecraftServer server) {
        Trial t = trial;
        long now = System.nanoTime();
        if (now - t.startNanos < 30_000_000_000L) return; // give it 30 s to settle
        double tps = ServerInfo.tpsValue(600);
        if (tps < t.minTps && tps < t.tpsBefore - 1) {
            trial = null;
            try {
                Backup b = read(t.backup);
                apply(b.values());
                Files.deleteIfExists(t.backup);
                notifyAdmins(server, String.format("Kestrel: undid %s's change (%s) because TPS fell to %.1f (was %.1f before).",
                        t.who, t.change, tps, t.tpsBefore));
            } catch (IOException | RuntimeException e) {
                KestrelCommon.LOG.error("Kestrel: automatic undo failed", e);
            }
        } else if (now > t.endNanos) {
            trial = null;
            notifyAdmins(server, String.format("Kestrel: keeping %s's change (%s), TPS %.1f.", t.who, t.change, tps));
        }
    }

    private static void notifyAdmins(MinecraftServer server, String message) {
        KestrelCommon.LOG.info(message);
        for (ServerPlayer p : server.getPlayerList().getPlayers())
            if (Access.admin(p.createCommandSourceStack())) p.sendSystemMessage(Component.literal(message));
    }

    // ---- start-up safety ------------------------------------------------------------------

    private static Path startingMarker() {
        return FMLPaths.GAMEDIR.get().resolve(".kestrel").resolve("server-starting");
    }

    private static void aboutToStart() {
        if (!KestrelConfig.master()) return; // switched off: touch no files
        Access.reload();
        Path marker = startingMarker();
        Path lastGood = backupDir().resolve("last-good.json");
        try {
            if (Files.exists(marker) && Access.get().undoChangeIfStartFails && Files.exists(lastGood)) {
                Backup good = read(lastGood);
                if (!good.values().equals(normalised(current()))) {
                    KestrelCommon.LOG.warn("Kestrel: the last server start didn't finish and settings changed since the last good start;"
                            + " restoring the settings from {} (current ones backed up)", good.time());
                    backup("Kestrel", "before restoring last good settings after a failed start");
                    apply(good.values());
                }
            }
            Files.createDirectories(marker.getParent());
            Files.writeString(marker, LocalDateTime.now().toString());
        } catch (IOException | RuntimeException e) {
            KestrelCommon.LOG.warn("Kestrel: start-up settings check failed", e);
        }
    }

    private static void started() {
        if (!KestrelConfig.master()) return;
        try {
            Files.deleteIfExists(startingMarker());
            Files.createDirectories(backupDir());
            Files.writeString(backupDir().resolve("last-good.json"),
                    GSON.toJson(new Backup(LocalDateTime.now().toString(), "Kestrel", "last successful server start", current())));
        } catch (IOException e) {
            KestrelCommon.LOG.warn("Kestrel: can't record the last good settings", e);
        }
    }

    /** Values as they come back from JSON (numbers as doubles), for comparing. */
    private static Map<String, Object> normalised(Map<String, Object> m) {
        return GSON.fromJson(GSON.toJson(m), Map.class);
    }

    // ---- commands -------------------------------------------------------------------------

    static LiteralArgumentBuilder<CommandSourceStack> configCommand() {
        return Commands.literal("config")
                .requires(Access::admin)
                .then(Commands.literal("list").executes(ctx -> list(ctx.getSource())))
                .then(Commands.literal("set")
                        .then(Commands.argument("setting", StringArgumentType.word())
                                .suggests((ctx, b) -> SharedSuggestionProvider.suggest(settable(ctx.getSource()), b))
                                .then(Commands.argument("value", StringArgumentType.word())
                                        .executes(SettingsGuard::set))))
                .then(Commands.literal("history").executes(ctx -> history(ctx.getSource())))
                .then(Commands.literal("undo").executes(ctx -> undo(ctx.getSource())))
                .then(Commands.literal("defaults").executes(ctx -> defaults(ctx.getSource())));
    }

    private static List<String> settable(CommandSourceStack s) {
        boolean owner = Access.owner(s);
        List<String> out = new ArrayList<>();
        for (String p : values().keySet()) if (owner || Access.editable(p)) out.add(p);
        return out;
    }

    private static int set(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack s = ctx.getSource();
        String path = StringArgumentType.getString(ctx, "setting"), value = StringArgumentType.getString(ctx, "value");
        String error = change(s, path, value);
        if (error != null) {
            s.sendFailure(Component.literal("Kestrel: " + error));
            return 0;
        }
        s.sendSuccess(() -> Component.literal("Kestrel: " + path + " = " + value + " (backup saved; /kestrel config undo to revert)"), false);
        return 1;
    }

    private static int list(CommandSourceStack s) {
        boolean owner = Access.owner(s);
        StringBuilder sb = new StringBuilder("Kestrel settings you can change:");
        values().forEach((path, v) -> {
            if (!owner && !Access.editable(path)) return;
            double[] lim = owner ? null : Access.limit(path);
            sb.append("\n  ").append(path).append(" = ").append(v.get());
            if (lim != null) sb.append("  (").append(fmt(lim[0])).append("..").append(fmt(lim[1])).append(")");
            if (RESTART.contains(path)) sb.append("  [restart]");
        });
        s.sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static int history(CommandSourceStack s) {
        try {
            List<Path> all = list();
            if (all.isEmpty()) {
                s.sendSuccess(() -> Component.literal("Kestrel: no setting changes yet."), false);
                return 1;
            }
            StringBuilder sb = new StringBuilder("Kestrel setting changes (newest first; undo goes back one at a time):");
            for (int i = 0; i < Math.min(10, all.size()); i++) {
                Backup b = read(all.get(i));
                String when = b.time().substring(0, Math.min(19, b.time().length())).replace('T', ' ');
                sb.append("\n  ").append(when)
                        .append("  ").append(b.who()).append(": ").append(b.change());
            }
            s.sendSuccess(() -> Component.literal(sb.toString()), false);
            return 1;
        } catch (IOException | RuntimeException e) {
            s.sendFailure(Component.literal("Kestrel: can't read the history: " + e.getMessage()));
            return 0;
        }
    }

    private static int undo(CommandSourceStack s) {
        try {
            List<Path> all = list();
            if (all.isEmpty()) {
                s.sendFailure(Component.literal("Kestrel: nothing to undo."));
                return 0;
            }
            Backup b = read(all.get(0));
            apply(b.values());
            Files.deleteIfExists(all.get(0));
            trial = null;
            notifyAdmins(s.getServer(), "Kestrel: " + s.getTextName() + " undid " + b.who() + "'s change (" + b.change() + ")");
            return 1;
        } catch (IOException | RuntimeException e) {
            s.sendFailure(Component.literal("Kestrel: undo failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int defaults(CommandSourceStack s) {
        Path backup = backup(s.getTextName(), "reset everything to defaults");
        if (backup == null) {
            s.sendFailure(Component.literal("Kestrel: couldn't write a backup first, so nothing was changed."));
            return 0;
        }
        Map<String, Object> defs = new LinkedHashMap<>();
        values().forEach((k, v) -> defs.put(k, v.getDefault()));
        apply(defs);
        trial = null;
        notifyAdmins(s.getServer(), "Kestrel: " + s.getTextName() + " reset all Kestrel settings to defaults (/kestrel config undo reverts)");
        return 1;
    }

    static LiteralArgumentBuilder<CommandSourceStack> accessCommand() {
        return Commands.literal("access")
                .requires(Access::owner)
                .then(Commands.literal("list").executes(ctx -> accessList(ctx.getSource())))
                .then(Commands.literal("reload").executes(ctx -> {
                    String r = Access.reload();
                    ctx.getSource().sendSuccess(() -> Component.literal("Kestrel access: " + r), true);
                    resendCommands(ctx.getSource().getServer());
                    return 1;
                }))
                .then(Commands.literal("grant")
                        .then(Commands.argument("players", GameProfileArgument.gameProfile())
                                .then(Commands.literal("admin").executes(ctx -> grant(ctx, Access.Role.ADMIN)))
                                .then(Commands.literal("profiler").executes(ctx -> grant(ctx, Access.Role.PROFILER)))
                                .then(Commands.literal("owner").executes(ctx -> grant(ctx, Access.Role.OWNER)))))
                .then(Commands.literal("revoke")
                        .then(Commands.argument("players", GameProfileArgument.gameProfile())
                                .executes(ctx -> grant(ctx, Access.Role.NONE))));
    }

    private static int grant(CommandContext<CommandSourceStack> ctx, Access.Role role) throws CommandSyntaxException {
        Collection<GameProfile> profiles = GameProfileArgument.getGameProfiles(ctx, "players");
        for (GameProfile p : profiles) Access.grant(p, role);
        String names = String.join(", ", profiles.stream().map(GameProfile::getName).toList());
        ctx.getSource().sendSuccess(() -> Component.literal("Kestrel: " + names + " -> "
                + (role == Access.Role.NONE ? "no Kestrel rights" : role.name().toLowerCase(Locale.ROOT))), true);
        resendCommands(ctx.getSource().getServer());
        return profiles.size();
    }

    private static int accessList(CommandSourceStack s) {
        StringBuilder sb = new StringBuilder("Kestrel access (config/kestrel-access.json):");
        if (Access.get().players.isEmpty()) sb.append("\n  nobody; only the console can change settings");
        for (Access.Entry e : Access.get().players) sb.append("\n  ").append(e.name).append(": ").append(e.role);
        sb.append("\nAdmins may change: ").append(String.join(", ", Access.get().editable));
        s.sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    /** Command visibility depends on the role, so players get a fresh command tree after a change. */
    private static void resendCommands(MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) server.getCommands().sendCommands(p);
    }

    private static String fmt(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }
}
