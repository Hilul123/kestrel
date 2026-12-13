package dev.kestrel.neoforge.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.KestrelCommon;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/** Server-side fixes for specific mods. Switch: config/kestrel-common.toml, section modFixes. */
public final class ModFixes {
    private ModFixes() {}

    // ---- Reliquified Artifacts: Helium Flamingo ----
    // Its swim listener searches every Curios slot for the flamingo on each swim check (several per
    // tick per player, ~60 us each). Equipment only changes between ticks, so Kestrel searches once per tick.

    public static volatile boolean flamingoSlots = true;
    private record Slots(long tick, List<?> slots) {}
    private static final Map<Player, Slots> FLAMINGO = Collections.synchronizedMap(new WeakHashMap<>());

    public static List<?> flamingoSlots(Player player, Operation<List<?>> original) {
        if (!flamingoSlots || player == null) return original.call(player);
        long tick = player.level().getGameTime();
        Slots s = FLAMINGO.get(player);
        if (s != null && s.tick == tick) return s.slots;
        List<?> slots = original.call(player);
        FLAMINGO.put(player, new Slots(tick, slots));
        return slots;
    }

    // ---- Relics: relic lookups on mobs ----
    // Relics asks "does this entity wear a roller skate / leafy mantle / ..." from several per-entity
    // events every tick, and each question walks all relic containers (Curios, hands, armor) again.
    // For mobs (not players, server only) Kestrel walks the containers once per tick and answers every
    // question of that tick from that list. The caller's filter still runs on each stack, once per call
    // and in the same order, so a stack whose data changed mid-tick is judged correctly.

    public static volatile boolean relicsLookupPerTick = true;
    private record Located(long tick, Iterable<?> containers, List<?> all, List<ItemStack> stacks) {}
    private static final Map<LivingEntity, Located> RELICS = new WeakHashMap<>();

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static List<?> relicsLocate(LivingEntity entity, Iterable<?> containers, Predicate<ItemStack> filter,
                                       Operation<List<?>> original) {
        if (!relicsLookupPerTick || entity == null || entity instanceof Player || entity.level().isClientSide()
                || !(entity.level() instanceof ServerLevel level) || !level.getServer().isSameThread()) {
            return original.call(entity, containers, filter);
        }
        long tick = level.getGameTime();
        Located l = RELICS.get(entity);
        if (l != null && l.tick == tick && l.containers == containers) {
            relicsCached++;
        } else {
            relicsWalks++;
            // Same walk as the original with a filter that accepts everything; it tests each unique stack
            // once, in the order the results are listed, so stacks.get(i) belongs to all.get(i).
            List<ItemStack> stacks = new ArrayList<>();
            List<?> all = original.call(entity, containers, (Predicate<ItemStack>) s -> stacks.add(s));
            if (all.size() != stacks.size()) return original.call(entity, containers, filter);
            l = new Located(tick, containers, all, stacks);
            RELICS.put(entity, l);
        }
        ArrayList result = new ArrayList<>();
        for (int i = 0; i < l.stacks.size(); i++) {
            if (filter.test(l.stacks.get(i))) result.add(l.all.get(i));
        }
        return result;
    }

    // ---- Draconic Evolution: armor attribute refresh on mobs ----
    // Every 10 ticks Draconic recomputes four attribute modifiers on every living entity. For a mob that
    // wears no Draconic item, all four come out empty, so the refresh only removes modifiers that are not
    // there. It still costs two Curios searches and four attribute lookups per mob. Kestrel checks the same
    // conditions once (gear in armor slots or Curios, any Draconic modifier present) and skips the
    // refresh only when it would change nothing. Players always get the original code.

    public static volatile boolean draconicMobRefresh = true;
    private static final ResourceLocation[] DE_IDS = {
            ResourceLocation.fromNamespaceAndPath("draconicevolution", "walk_speed"),
            ResourceLocation.fromNamespaceAndPath("draconicevolution", "fly_speed"),
            ResourceLocation.fromNamespaceAndPath("draconicevolution", "step_height"),
            ResourceLocation.fromNamespaceAndPath("draconicevolution", "aqua_speed")};
    @SuppressWarnings("unchecked")
    private static final Holder<Attribute>[] DE_ATTRS = new Holder[]{
            Attributes.MOVEMENT_SPEED, Attributes.FLYING_SPEED, Attributes.STEP_HEIGHT, Attributes.SUBMERGED_MINING_SPEED};
    private static volatile boolean deBroken;
    private static Field deData;
    private static Class<?> deArmor;
    private static MethodHandle deFindItem;

    /** True when the original refresh would do nothing for this entity. */
    public static boolean draconicSkipUpdate(LivingEntity entity, Object abilities) {
        if (!draconicMobRefresh || deBroken || entity == null || abilities == null || entity instanceof Player
                || entity.level().isClientSide()
                || !abilities.getClass().getName().equals("com.brandon3055.draconicevolution.handlers.ModularArmorEventHandler$ArmorAbilities")) {
            return false;
        }
        try {
            if (deData == null) {
                Field f = abilities.getClass().getDeclaredField("data");
                f.setAccessible(true);
                deArmor = Class.forName("com.brandon3055.draconicevolution.items.equipment.IModularArmor", false, abilities.getClass().getClassLoader());
                Class<?> em = Class.forName("com.brandon3055.draconicevolution.integration.equipment.EquipmentManager", false, abilities.getClass().getClassLoader());
                deFindItem = MethodHandles.publicLookup().findStatic(em, "findItem",
                        MethodType.methodType(ItemStack.class, Predicate.class, LivingEntity.class));
                deData = f;
            }
            // walk / fly speed: only set when some Draconic item added speed data this tick
            if (deData.get(abilities) != null) {
                draconicRun++;
                return false;
            }
            // step height / aqua speed: only set with Draconic armor in the chest slot or Curios (same lookup as IModularArmor.getArmor)
            if (deArmor.isInstance(entity.getItemBySlot(EquipmentSlot.CHEST).getItem())) {
                draconicRun++;
                return false;
            }
            Predicate<ItemStack> isArmor = s -> deArmor.isInstance(s.getItem());
            ItemStack curio = (ItemStack) deFindItem.invokeExact(isArmor, entity);
            if (deArmor.isInstance(curio.getItem())) {
                draconicRun++;
                return false;
            }
            // with nothing to add, the refresh only removes old modifiers; skip only if there are none
            for (int i = 0; i < DE_IDS.length; i++) {
                AttributeInstance inst = entity.getAttribute(DE_ATTRS[i]);
                if (inst != null && inst.hasModifier(DE_IDS[i])) {
                    draconicRun++;
                    return false;
                }
            }
            draconicSkipped++;
            return true;
        } catch (Throwable e) {
            deBroken = true;
            KestrelCommon.LOG.warn("Kestrel: Draconic armor fix disabled, Draconic code differs from what Kestrel expects", e);
            return false;
        }
    }

    // ---- Utilitarian: sound muffler search ----
    // For every sound it looks for a muffler within a few blocks and loads point-of-interest data from disk
    // (on the server thread) for any chunk in that box that isn't loaded. Those chunks are at the edge of the
    // loaded area, far from every player, so nobody could hear the sound anyway. Kestrel skips them.

    public static volatile boolean utilitarianLoadedOnly = true;
    public static long poiSkipped;

    public static boolean skipUnloadedPoi(ServerLevel level, long section) {
        if (!utilitarianLoadedOnly || level == null) return false;
        int x = net.minecraft.core.SectionPos.x(section), z = net.minecraft.core.SectionPos.z(section);
        if (level.getChunkSource().hasChunk(x, z)) return false;
        poiSkipped++;
        return true;
    }

    // ---- Twilight Forest: "which mobs may spawn here" (PotentialSpawns, thousands of calls per second) ----
    // TF looks up the structures of the chunk on every call, only to find that almost no chunk has a TF
    // landmark. Which structures a loaded chunk has never changes, so Kestrel remembers per chunk whether it
    // has one; chunks without one answer at once (same result as TF's), chunks with one go through TF as before.

    public static volatile boolean tfSpawnCache = true;
    public static long tfCacheHits, tfCacheMisses;
    private static final java.util.Map<net.minecraft.world.level.StructureManager, it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap>
            TF_NO_LANDMARK = new java.util.WeakHashMap<>();
    private static Class<?> tfControlled;
    private static boolean tfBroken;

    /** True = this chunk has no TF landmark, so TF's answer is "no special list" (null). Server thread only. */
    public static boolean tfNoLandmark(net.minecraft.world.level.StructureManager structures, net.minecraft.core.BlockPos pos) {
        if (!tfSpawnCache || tfBroken || structures == null) return false;
        var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread()) return false;
        try {
            if (tfControlled == null) tfControlled = Class.forName("twilightforest.world.components.structures.util.ControlledSpawns");
            var map = TF_NO_LANDMARK.computeIfAbsent(structures, k -> new it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap());
            if (map.size() > 65536) map.clear();
            long key = net.minecraft.world.level.ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
            if (map.containsKey(key)) {
                tfCacheHits++;
                return map.get(key);
            }
            tfCacheMisses++;
            boolean none = structures.startsForStructure(new net.minecraft.world.level.ChunkPos(pos), s -> tfControlled.isInstance(s)).isEmpty();
            map.put(key, none);
            return none;
        } catch (Throwable t) {
            tfBroken = true;
            KestrelCommon.LOG.warn("Kestrel: Twilight Forest spawn cache switched itself off", t);
            return false;
        }
    }

    // ---- XyCraft: idle level systems ----
    // LevelSystemBase.tick(event, header, hook) runs for every system, level and tick: attachment lookup, a
    // dimension name string for the profiler, then the hook. Kestrel skips the call when it can't do anything:
    // - client levels (XyCraft returns at once there),
    // - "pre" for systems that don't override preTick (the hook is empty),
    // - "post" for systems that don't override postTick at all, or that use ServerBlockTickSystem's postTick
    //   without overriding tickSystem and have no tracked positions in this level (the loop has nothing to visit).

    public static volatile boolean xycraftSkipIdle = true;
    public static long xycraftSkipped, xycraftRun;
    private static final java.util.Map<Class<?>, int[]> XY_KIND = new java.util.concurrent.ConcurrentHashMap<>();
    private static java.lang.invoke.MethodHandle xyGetData, xyChunkMap;
    private static boolean xyBroken;
    private static final int PRE_EMPTY = 1, POST_EMPTY = 2, POST_BLOCK_LOOP = 4;

    public static boolean xycraftSkip(Object system, net.neoforged.neoforge.event.tick.LevelTickEvent event, String header) {
        if (!xycraftSkipIdle || xyBroken) return false;
        try {
            var level = event.getLevel();
            if (level.isClientSide()) {
                xycraftSkipped++;
                return true;
            }
            int kind = XY_KIND.computeIfAbsent(system.getClass(), ModFixes::xyKind)[0];
            boolean pre = header.endsWith(".pre");
            if (pre) {
                if ((kind & PRE_EMPTY) != 0) {
                    xycraftSkipped++;
                    return true;
                }
            } else if ((kind & POST_EMPTY) != 0) {
                xycraftSkipped++;
                return true;
            } else if ((kind & POST_BLOCK_LOOP) != 0) {
                Object data = xyGetData.invoke(system, level);
                Object map = data == null ? null : xyChunkMap.invoke(data);
                if (map instanceof java.util.Map<?, ?> m && m.isEmpty()) {
                    xycraftSkipped++;
                    return true;
                }
            }
            xycraftRun++;
            return false;
        } catch (Throwable t) {
            xyBroken = true;
            KestrelCommon.LOG.warn("Kestrel: XyCraft idle-system skip switched itself off", t);
            return false;
        }
    }

    private static int[] xyKind(Class<?> c) {
        try {
            ClassLoader cl = c.getClassLoader();
            Class<?> base = Class.forName("tv.soaryn.xycraft.core.content.systems.LevelSystemBase", false, cl);
            Class<?> blockSys = Class.forName("tv.soaryn.xycraft.core.content.systems.ServerBlockTickSystem", false, cl);
            Class<?> dataType = Class.forName("tv.soaryn.xycraft.core.content.systems.ISystemData", false, cl);
            Class<?> ev = net.neoforged.neoforge.event.tick.LevelTickEvent.class;
            if (xyGetData == null) {
                var lookup = java.lang.invoke.MethodHandles.publicLookup();
                xyGetData = lookup.unreflect(base.getMethod("getData", net.minecraft.world.level.Level.class));
                Class<?> att = Class.forName("tv.soaryn.xycraft.core.content.systems.BlockTickSystemLevelAttachment", false, cl);
                xyChunkMap = lookup.unreflectGetter(att.getField("ChunkMap"));
            }
            int kind = 0;
            if (declaringOf(c, "preTick", ev, dataType) == base) kind |= PRE_EMPTY;
            Class<?> post = declaringOf(c, "postTick", ev, dataType);
            if (post == base) kind |= POST_EMPTY;
            else if (post == blockSys && blockSys.isAssignableFrom(c)) {
                // ServerBlockTickSystem.postTick: only skippable if tickSystem is still the empty base hook
                Class<?> ts = declaringOf(c, "tickSystem", net.minecraft.server.level.ServerLevel.class,
                        Class.forName("tv.soaryn.xycraft.core.content.systems.BlockTickSystemLevelAttachment", false, cl), long.class);
                if (ts == blockSys) kind |= POST_BLOCK_LOOP;
            }
            return new int[]{kind};
        } catch (Throwable t) {
            return new int[]{0}; // unknown shape: never skip
        }
    }

    /** The class that declares the most specific (non-bridge-aware) version of a method, or null. */
    private static Class<?> declaringOf(Class<?> c, String name, Class<?>... params) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            for (java.lang.reflect.Method m : k.getDeclaredMethods()) {
                if (!m.getName().equals(name) || m.getParameterCount() != params.length) continue;
                Class<?>[] p = m.getParameterTypes();
                boolean ok = true;
                for (int i = 0; i < p.length; i++) {
                    // a subclass override may narrow the data type; any matching arity + compatible types counts
                    if (!(p[i] == params[i] || params[i].isAssignableFrom(p[i]))) { ok = false; break; }
                }
                if (ok) return k;
            }
        }
        return null;
    }

    // ---- counters for /kestrel profile (server thread only) ----
    private static long relicsWalks, relicsCached, draconicSkipped, draconicRun;

    static void resetStats() {
        relicsWalks = relicsCached = draconicSkipped = draconicRun = poiSkipped = 0;
        tfCacheHits = tfCacheMisses = 0;
        xycraftSkipped = xycraftRun = 0;
    }

    static String statsLine(long ticks) {
        double t = Math.max(1, ticks);
        return String.format(java.util.Locale.ROOT,
                "mod fixes: relics lookups %.1f walked / %.1f from this tick's list per tick (%s); draconic mob refresh %.1f skipped / %.1f run per tick (%s)%s",
                relicsWalks / t, relicsCached / t, relicsLookupPerTick ? "on" : "off",
                draconicSkipped / t, draconicRun / t, draconicMobRefresh ? "on" : "off", deBroken ? " DRACONIC FIX SWITCHED ITSELF OFF" : "")
                + String.format(java.util.Locale.ROOT, "; utilitarian muffler disk reads avoided %d", poiSkipped)
                + String.format(java.util.Locale.ROOT, "; twilight forest spawn checks %.0f/s answered from cache, %.0f/s looked up (%s)",
                tfCacheHits / t * 20, tfCacheMisses / t * 20, tfSpawnCache && !tfBroken ? "on" : "off")
                + String.format(java.util.Locale.ROOT, "; xycraft idle system calls %.0f/s skipped, %.0f/s run (%s)",
                xycraftSkipped / t * 20, xycraftRun / t * 20, xycraftSkipIdle && !xyBroken ? "on" : "off");
    }

    // ---- Aether: cape check through a parallel stream (client, every player model lookup) ----
    public static volatile boolean aetherSequentialCape = true;

    // ---- Cosmetic Armor Reworked: saving ----
    // It writes each player's cosmetic armor file on the server thread with a forced disk sync on every
    // autosave (~100 ms). Kestrel writes it on a background thread instead, in order, and waits for
    // pending writes before reading a file or when the server stops.

    public static volatile boolean cosmeticAsyncSave = true;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Kestrel mod save writer");
        t.setDaemon(true);
        return t;
    });

    public static void writeLater(Runnable write) {
        if (!cosmeticAsyncSave) {
            write.run();
            return;
        }
        IO.execute(() -> {
            try {
                write.run();
            } catch (Throwable e) {
                KestrelCommon.LOG.error("Kestrel: background save failed", e);
            }
        });
    }

    /** Waits until every queued write is on disk. */
    public static void flushWrites() {
        try {
            IO.submit(() -> {}).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            KestrelCommon.LOG.warn("Kestrel: waiting for background saves failed", e);
        }
    }

    static void reloadConfig() {
        try {
            flamingoSlots = KestrelConfig.on(KestrelConfig.FLAMINGO_SLOTS);
            relicsLookupPerTick = KestrelConfig.on(KestrelConfig.RELICS_LOOKUP);
            draconicMobRefresh = KestrelConfig.on(KestrelConfig.DRACONIC_MOBS);
            utilitarianLoadedOnly = KestrelConfig.on(KestrelConfig.UTILITARIAN_POI);
            tfSpawnCache = KestrelConfig.on(KestrelConfig.TF_SPAWN_CACHE);
            xycraftSkipIdle = KestrelConfig.on(KestrelConfig.XYCRAFT_IDLE);
            cosmeticAsyncSave = KestrelConfig.on(KestrelConfig.COSMETIC_ASYNC_SAVE);
            aetherSequentialCape = KestrelConfig.on(KestrelConfig.AETHER_CAPE);
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }
}
