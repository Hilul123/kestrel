package dev.kestrel.neoforge.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.KestrelCommon;
import net.minecraft.world.entity.player.Player;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
            cosmeticAsyncSave = KestrelConfig.on(KestrelConfig.COSMETIC_ASYNC_SAVE);
            aetherSequentialCape = KestrelConfig.on(KestrelConfig.AETHER_CAPE);
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }
}
