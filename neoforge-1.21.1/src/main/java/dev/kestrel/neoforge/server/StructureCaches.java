package dev.kestrel.neoforge.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.KestrelCommon;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.neoforged.fml.loading.FMLPaths;

import java.io.DataOutputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.LongAdder;

/**
 * Caches around structure building, all of them invisible in the world:
 * <ul>
 *   <li><b>Upgrade cache</b>: many mods ship structure files (.nbt) saved in old Minecraft versions;
 *   the game upgrades them block by block (DataFixer) every time it loads one. Kestrel saves the
 *   upgraded copy in {@code .kestrel/cache/structures/}, keyed by a hash of the original file's
 *   content, so a changed file is simply upgraded again.</li>
 *   <li><b>Keep templates loaded</b>: vanilla keeps loaded templates for the whole session. ModernFix
 *   lets the garbage collector drop them, which in a big pack means loading the same file over and
 *   over. Kestrel keeps them like vanilla does.</li>
 *   <li><b>Terrain height cache</b>: structures ask "how high is the ground here" before the terrain
 *   exists, which computes a whole noise column each time, often for the same columns.</li>
 * </ul>
 */
public final class StructureCaches {
    private StructureCaches() {}

    public static volatile boolean upgradeCache = true;
    public static volatile boolean keepTemplates = false;
    public static volatile boolean heightCache = true;

    // Stats, reset when a profile starts.
    public static final LongAdder upgradeHits = new LongAdder();
    public static final LongAdder upgradeHitNanos = new LongAdder();
    public static final LongAdder upgrades = new LongAdder();
    public static final LongAdder upgradeNanos = new LongAdder();
    public static final LongAdder keptHits = new LongAdder();
    public static final LongAdder heightHits = new LongAdder();

    private static final int CURRENT = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Kestrel structure cache writer");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    private static Path dir() {
        return FMLPaths.GAMEDIR.get().resolve(".kestrel").resolve("cache").resolve("structures");
    }

    /** Replaces {@code DataFixTypes.STRUCTURE.updateToCurrentVersion(fixer, tag, version)}. */
    public static CompoundTag upgrade(CompoundTag tag, int version, Operation<CompoundTag> original, Object[] args) {
        if (!upgradeCache || version >= CURRENT) return original.call(args);
        long t = System.nanoTime();
        Path file = null;
        try {
            file = dir().resolve(hash(tag) + "-" + CURRENT + ".nbt");
            if (Files.isRegularFile(file)) {
                CompoundTag cached = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
                upgradeHits.increment();
                upgradeHitNanos.add(System.nanoTime() - t);
                return cached;
            }
        } catch (Exception e) {
            KestrelCommon.LOG.debug("Kestrel: structure cache read failed, upgrading normally", e);
        }
        long u = System.nanoTime();
        CompoundTag upgraded = original.call(args);
        upgrades.increment();
        upgradeNanos.add(System.nanoTime() - u);
        if (file != null) save(file, upgraded.copy());
        return upgraded;
    }

    private static void save(Path file, CompoundTag tag) {
        WRITER.execute(() -> {
            try {
                Files.createDirectories(file.getParent());
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp" + Thread.currentThread().getId());
                NbtIo.writeCompressed(tag, tmp);
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception e) {
                KestrelCommon.LOG.debug("Kestrel: couldn't write structure cache file {}", file, e);
            }
        });
    }

    private static String hash(CompoundTag tag) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (DataOutputStream out = new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(), md))) {
            NbtIo.write(tag, out);
        }
        return HexFormat.of().formatHex(md.digest());
    }

    // ---- terrain height ----

    /** The world part is its height range only: callers pass short-lived wrapper objects. */
    private record HeightKey(Object generator, Object randomState, int minY, int height, int type, int x, int z) {}

    private static final Map<HeightKey, Integer> HEIGHTS = new ConcurrentHashMap<>();
    private static final int MAX_HEIGHTS = 200_000;

    public static Integer cachedHeight(Object generator, Object randomState, int minY, int height, int type, int x, int z) {
        if (!heightCache) return null;
        Integer h = HEIGHTS.get(new HeightKey(generator, randomState, minY, height, type, x, z));
        if (h != null) heightHits.increment();
        return h;
    }

    public static void storeHeight(Object generator, Object randomState, int minY, int levelHeight, int type, int x, int z, int height) {
        if (!heightCache) return;
        if (HEIGHTS.size() >= MAX_HEIGHTS) HEIGHTS.clear();
        HEIGHTS.put(new HeightKey(generator, randomState, minY, levelHeight, type, x, z), height);
    }

    /** Server stopped: drop references to its worlds. */
    public static void clear() {
        HEIGHTS.clear();
    }

    static void resetStats() {
        for (LongAdder a : new LongAdder[]{upgradeHits, upgradeHitNanos, upgrades, upgradeNanos, keptHits, heightHits}) a.reset();
    }

    static String statsLine() {
        return String.format(java.util.Locale.ROOT,
                "structure caches: old-format templates %d upgraded (%.0f ms) / %d from Kestrel's cache (%.0f ms); %d reloads avoided by keeping templates; %d terrain heights from cache",
                upgrades.sum(), upgradeNanos.sum() / 1e6, upgradeHits.sum(), upgradeHitNanos.sum() / 1e6, keptHits.sum(), heightHits.sum());
    }

    static void reloadConfig() {
        try {
            upgradeCache = KestrelConfig.on(KestrelConfig.STRUCTURE_UPGRADE_CACHE);
            keepTemplates = KestrelConfig.on(KestrelConfig.KEEP_TEMPLATES);
            heightCache = KestrelConfig.on(KestrelConfig.HEIGHT_CACHE);
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }
}
