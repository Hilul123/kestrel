package dev.kestrel.neoforge.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.KestrelCommon;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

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
        if (l == null || l.tick != tick || l.containers != containers) {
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
            cosmeticAsyncSave = KestrelConfig.on(KestrelConfig.COSMETIC_ASYNC_SAVE);
            aetherSequentialCape = KestrelConfig.on(KestrelConfig.AETHER_CAPE);
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }
}
