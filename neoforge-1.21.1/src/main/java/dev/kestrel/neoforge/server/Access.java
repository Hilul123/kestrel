package dev.kestrel.neoforge.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import dev.kestrel.neoforge.KestrelCommon;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Who may do what with Kestrel on a server. Kept in config/kestrel-access.json, which no player can
 * edit from the game (only the owner, on disk or from the console). By default nobody but the
 * console can change anything; being an operator alone gives no Kestrel rights.
 * <ul>
 *   <li><b>owner</b>: everything, including granting roles and settings outside the limits.
 *       The console/RCON and the host of a singleplayer world are always owners.</li>
 *   <li><b>admin</b>: may change the settings listed in "editable", within "limits", and roll back.</li>
 *   <li><b>profiler</b>: may run /kestrel profile and /kestrel chunks (read-only, but costs some TPS while running).</li>
 * </ul>
 */
public final class Access {
    private Access() {}

    public enum Role { NONE, PROFILER, ADMIN, OWNER }

    /** The file's shape. Field names are what the owner sees in the JSON. */
    static final class File {
        String _help = "Kestrel server access. Roles: owner (everything, grants roles), admin (change the 'editable' settings within 'limits',"
                + " roll back), profiler (run /kestrel profile and /kestrel chunks). The console is always owner; operators get nothing by"
                + " default. After editing this file: /kestrel access reload. Players: {\"name\": ..., \"uuid\": ..., \"role\": ...}.";
        List<Entry> players = new ArrayList<>();
        /** Setting paths admins may change ("section.key", or "section.*"). */
        List<String> editable = new ArrayList<>(List.of(
                "mobAi.enabled", "mobAi.distance",
                "worldgen.parallelSteps", "worldgen.parallelStructureStarts",
                "structures.fastLayouts", "structures.upgradeCache", "structures.terrainHeightCache",
                "modFixes.*"));
        /** Allowed range for numeric settings when an admin changes them: [min, max]. */
        Map<String, List<Double>> limits = new LinkedHashMap<>(Map.of(
                "mobAi.distance", List.of(32.0, 128.0),
                "worldgen.threads", List.of(0.0, (double) Math.max(1, Runtime.getRuntime().availableProcessors() - 1)),
                "worldgen.chunksAtOnce", List.of(0.0, 64.0),
                "structures.maxPieceChecks", List.of(20000.0, 200000.0)));
        /** After an admin's change: if TPS falls below minTps within watchSeconds, the change is undone. */
        AutoRollback autoRollback = new AutoRollback();
        /** If the server fails to start after a change made in game, start with the settings from before it. */
        boolean undoChangeIfStartFails = true;
    }

    static final class Entry {
        String name;
        String uuid;
        String role;

        Entry(String name, String uuid, String role) {
            this.name = name;
            this.uuid = uuid;
            this.role = role;
        }
    }

    static final class AutoRollback {
        boolean enabled = true;
        double minTps = 15;
        int watchSeconds = 120;
        boolean alsoForOwners = false;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static volatile File file = new File();

    static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve("kestrel-access.json");
    }

    static File get() {
        return file;
    }

    /** Loads the file, creating it with safe defaults if missing. A broken file keeps the safe defaults (nobody but the console). */
    public static synchronized String reload() {
        Path p = path();
        try {
            if (!Files.exists(p)) {
                file = new File();
                if (!KestrelConfig.master()) return "no access file (Kestrel is switched off)";
                save();
                return "created " + p.getFileName() + " with safe defaults";
            }
            File loaded = GSON.fromJson(Files.readString(p), File.class);
            if (loaded == null) throw new IOException("empty file");
            File defaults = new File();
            if (loaded.players == null) loaded.players = defaults.players;
            if (loaded.editable == null) loaded.editable = defaults.editable;
            if (loaded.limits == null) loaded.limits = defaults.limits;
            if (loaded.autoRollback == null) loaded.autoRollback = defaults.autoRollback;
            file = loaded;
            return "loaded " + loaded.players.size() + " player(s)";
        } catch (IOException | RuntimeException e) {
            KestrelCommon.LOG.error("Kestrel: {} is broken, using safe defaults (only the console may change settings)", p, e);
            file = new File();
            return "file is broken (" + e.getMessage() + "); using safe defaults until it is fixed";
        }
    }

    static synchronized void save() {
        try {
            Files.createDirectories(path().getParent());
            Files.writeString(path(), GSON.toJson(file));
        } catch (IOException e) {
            KestrelCommon.LOG.error("Kestrel: can't write {}", path(), e);
        }
    }

    public static Role role(CommandSourceStack source) {
        // Console/RCON: no entity and level 4. Command blocks (level 2) get nothing, and "/execute as <mob>" from a
        // player has an entity, so it can't pass for the console.
        if (source.getEntity() == null) return source.hasPermission(4) ? Role.OWNER : Role.NONE;
        if (!(source.getEntity() instanceof ServerPlayer player)) return Role.NONE;
        MinecraftServer server = source.getServer();
        if (server.isSingleplayerOwner(player.getGameProfile())) return Role.OWNER;
        return role(player.getUUID());
    }

    static Role role(UUID uuid) {
        String id = uuid.toString();
        for (Entry e : file.players)
            if (id.equalsIgnoreCase(e.uuid)) return parse(e.role);
        return Role.NONE;
    }

    static Role parse(String role) {
        try {
            return Role.valueOf(role.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return Role.NONE;
        }
    }

    public static boolean any(CommandSourceStack s) {
        return role(s) != Role.NONE;
    }

    public static boolean profiler(CommandSourceStack s) {
        return role(s).compareTo(Role.PROFILER) >= 0;
    }

    public static boolean admin(CommandSourceStack s) {
        return role(s).compareTo(Role.ADMIN) >= 0;
    }

    public static boolean owner(CommandSourceStack s) {
        return role(s) == Role.OWNER;
    }

    static synchronized void grant(GameProfile profile, Role role) {
        file.players.removeIf(e -> profile.getId().toString().equalsIgnoreCase(e.uuid));
        if (role != Role.NONE)
            file.players.add(new Entry(profile.getName(), profile.getId().toString(), role.name().toLowerCase(Locale.ROOT)));
        save();
    }

    static boolean editable(String path) {
        for (String e : file.editable) {
            if (e.equals(path) || e.equals("*")) return true;
            if (e.endsWith(".*") && path.startsWith(e.substring(0, e.length() - 1))) return true;
        }
        return false;
    }

    /** Admin limits for a numeric setting, or null. */
    static double[] limit(String path) {
        List<Double> l = file.limits.get(path);
        return l == null || l.size() != 2 ? null : new double[]{l.get(0), l.get(1)};
    }
}
