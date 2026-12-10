package dev.kestrel.neoforge;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import org.slf4j.Logger;

/**
 * Kestrel's client half (the common half is {@link KestrelCommon}). Loaded at startup like any other mod; once the game has finished
 * loading it starts watching the mods folder and hot-loads new mods.
 */
@Mod(value = KestrelMod.MODID, dist = Dist.CLIENT)
public final class KestrelMod {
    public static final String MODID = KestrelCommon.MODID;
    static final Logger LOG = KestrelCommon.LOG;
    /** Unbound by default; the screen is also reachable from the Mods list's Config button. */
    static final KeyMapping OPEN_SCREEN = new KeyMapping("key.kestrel.open", InputConstants.UNKNOWN.getValue(), "key.categories.kestrel");

    public KestrelMod(IEventBus modBus, ModContainer container) {
        modBus.addListener(AddPackFindersEvent.class, HotPacks::onAddPackFinders);
        modBus.addListener(RegisterKeyMappingsEvent.class, e -> e.register(OPEN_SCREEN));
        modBus.addListener(FMLLoadCompleteEvent.class, e -> e.enqueueWork(KestrelClient::start));
        // Start reading the JEI search cache for this server as soon as we log in, before JEI needs it.
        if (net.neoforged.fml.ModList.get().isLoaded("jei"))
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                    net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingIn.class,
                    e -> dev.kestrel.neoforge.jei.JeiSearchCache.start());
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                net.neoforged.neoforge.client.event.ScreenEvent.Init.Post.class, MenuButtons::onInit);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingIn.class, e -> {
                    dev.kestrel.neoforge.client.ClientServerHealth.reset();
                    dev.kestrel.neoforge.net.ServerInfoPayloads.latest = java.util.List.of();
                });
        container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new KestrelScreen(parent));
    }
}
