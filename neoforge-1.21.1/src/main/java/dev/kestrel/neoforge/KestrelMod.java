package dev.kestrel.neoforge;

import com.mojang.logging.LogUtils;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import org.slf4j.Logger;

/**
 * Kestrel's in-game half. Loaded at startup like any other mod; once the game has finished
 * loading it starts watching the mods folder and hot-loads new client-only mods.
 */
@Mod(value = KestrelMod.MODID, dist = Dist.CLIENT)
public final class KestrelMod {
    public static final String MODID = "kestrel";
    static final Logger LOG = LogUtils.getLogger();

    public KestrelMod(IEventBus modBus) {
        modBus.addListener(AddPackFindersEvent.class, HotPacks::onAddPackFinders);
        modBus.addListener(FMLLoadCompleteEvent.class, e -> e.enqueueWork(KestrelClient::start));
    }
}
