package dev.kestrel.neoforge.jei;

import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.gui.ingredients.ListElementInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import com.mojang.logging.LogUtils;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Saves the tooltip text JEI collects for its search index, so the next join with the same
 * JEI version, mods, language and server can skip generating it.
 * <p>
 * The cache file name is a hash of everything the text depends on, so any change (a JEI update,
 * a mod added or updated, another server, another language) simply misses and a fresh file is
 * written. Only search results can be affected by a stale entry; tooltips you see are always live.
 * Delete {@code .kestrel/cache/jei} to clear it.
 */
public final class JeiSearchCache {
    private JeiSearchCache() {}

    private static final Logger LOG = LogUtils.getLogger();
    private static final int FORMAT = 1;
    private static final int KEEP_FILES = 6;

    private static volatile CompletableFuture<Map<String, Set<String>>> loading;
    private static volatile String key;
    private static final Map<String, Set<String>> seen = new ConcurrentHashMap<>();
    private static final AtomicInteger hits = new AtomicInteger();
    private static final AtomicInteger misses = new AtomicInteger();
    private static final AtomicLong missNanos = new AtomicLong();
    private static final ThreadLocal<Long> missStart = new ThreadLocal<>();
    private static volatile boolean broken;

    private static Path dir() {
        return FMLPaths.GAMEDIR.get().resolve(".kestrel").resolve("cache").resolve("jei");
    }

    private static Map<String, Set<String>> loaded() {
        try {
            if (loading == null) start();
            return loading.join();
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    /** Computes the cache key for the current world/server and starts reading the file in the background. */
    public static synchronized void start() {
        if (!dev.kestrel.neoforge.server.KestrelConfig.master()) return;
        String newKey = computeKey();
        seen.clear();
        hits.set(0);
        misses.set(0);
        missNanos.set(0);
        if (newKey.equals(key) && loading != null) return;
        key = newKey;
        Path file = dir().resolve(newKey + ".bin");
        loading = CompletableFuture.supplyAsync(() -> read(file));
    }

    public static Set<String> lookup(ListElementInfo<?> info, IIngredientManager manager) {
        if (broken || !dev.kestrel.neoforge.server.KestrelConfig.master()) return null;
        try {
            String uid = uid(info, manager);
            Set<String> cached = loaded().get(uid);
            if (cached == null) return null;
            seen.put(uid, cached);
            hits.incrementAndGet();
            return cached;
        } catch (RuntimeException | LinkageError e) {
            disable(e);
            return null;
        }
    }

    public static void missStarted() {
        if (!broken) missStart.set(System.nanoTime());
    }

    public static void record(ListElementInfo<?> info, IIngredientManager manager, Set<String> strings) {
        if (broken || strings == null || !dev.kestrel.neoforge.server.KestrelConfig.master()) return;
        Long started = missStart.get();
        missStart.remove();
        try {
            if (started != null) missNanos.addAndGet(System.nanoTime() - started);
            misses.incrementAndGet();
            seen.put(uid(info, manager), Set.copyOf(strings));
        } catch (RuntimeException | LinkageError e) {
            disable(e);
        }
    }

    /** JEI finished its search index: log what the cache did and save if anything new was learned. */
    public static void buildFinished() {
        if (broken || seen.isEmpty() || !dev.kestrel.neoforge.server.KestrelConfig.master()) return;
        int h = hits.get(), m = misses.get();
        LOG.info("Kestrel: JEI search cache: {} items from cache, {} generated ({} ms spent generating)",
                h, m, missNanos.get() / 1_000_000);
        if (m == 0) return;
        Map<String, Set<String>> snapshot = Map.copyOf(seen);
        Path file = dir().resolve(key + ".bin");
        // Rejoining in this session uses what was just built, not the (older or missing) file read at login.
        loading = CompletableFuture.completedFuture(snapshot);
        CompletableFuture.runAsync(() -> write(file, snapshot));
        misses.set(0);
        hits.set(0);
        missNanos.set(0);
    }

    private static void disable(Throwable e) {
        if (broken) return;
        broken = true;
        LOG.warn("Kestrel: JEI search cache switched off (this JEI version works differently)", e);
    }

    private static <V> String uid(ListElementInfo<V> info, IIngredientManager manager) {
        ITypedIngredient<V> typed = info.getTypedIngredient();
        IIngredientHelper<V> helper = manager.getIngredientHelper(typed.getType());
        @SuppressWarnings("deprecation")
        String id = helper.getUniqueId(typed.getIngredient(), UidContext.Ingredient);
        return typed.getType().getUid() + "|" + id;
    }

    private static String computeKey() {
        StringBuilder sb = new StringBuilder("kestrel-jei-search:").append(FORMAT).append('\n');
        List<String> mods = new ArrayList<>();
        ModList.get().forEachModContainer((id, c) -> mods.add(id + "@" + c.getModInfo().getVersion()));
        mods.sort(null);
        mods.forEach(m -> sb.append(m).append('\n'));
        Minecraft mc = Minecraft.getInstance();
        sb.append("lang=").append(mc.getLanguageManager().getSelected()).append('\n');
        sb.append("advancedTooltips=").append(mc.options.advancedItemTooltips).append('\n');
        ServerData server = mc.getCurrentServer();
        if (server != null) sb.append("server=").append(server.ip).append('\n');
        else if (mc.getSingleplayerServer() != null)
            sb.append("world=").append(mc.getSingleplayerServer().getWorldData().getLevelName()).append('\n');
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Set<String>> read(Path file) {
        if (!Files.isRegularFile(file)) return Map.of();
        long started = System.nanoTime();
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            if (in.readInt() != FORMAT) return Map.of();
            int count = in.readInt();
            Map<String, Set<String>> out = new ConcurrentHashMap<>(count * 2);
            for (int i = 0; i < count; i++) {
                String uid = in.readUTF();
                int n = in.readInt();
                String[] strings = new String[n];
                for (int j = 0; j < n; j++) strings[j] = in.readUTF();
                out.put(uid, Set.of(strings));
            }
            LOG.info("Kestrel: loaded JEI search cache ({} items) in {} ms", count, (System.nanoTime() - started) / 1_000_000);
            return out;
        } catch (IOException | RuntimeException e) {
            LOG.warn("Kestrel: ignoring unreadable JEI search cache {}", file, e);
            return Map.of();
        }
    }

    private static void write(Path file, Map<String, Set<String>> data) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp))))) {
                out.writeInt(FORMAT);
                out.writeInt(data.size());
                for (var e : data.entrySet()) {
                    out.writeUTF(e.getKey());
                    out.writeInt(e.getValue().size());
                    for (String s : e.getValue()) out.writeUTF(s);
                }
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            prune();
            LOG.info("Kestrel: saved JEI search cache ({} items)", data.size());
        } catch (IOException | RuntimeException e) {
            LOG.warn("Kestrel: couldn't save JEI search cache", e);
        }
    }

    /** Keeps the newest few cache files (one per server/modpack state). */
    private static void prune() throws IOException {
        try (Stream<Path> files = Files.list(dir())) {
            List<Path> bins = files.filter(p -> p.toString().endsWith(".bin"))
                    .sorted(Comparator.comparing((Path p) -> p.toFile().lastModified()).reversed()).toList();
            for (int i = KEEP_FILES; i < bins.size(); i++) Files.deleteIfExists(bins.get(i));
        }
    }
}
