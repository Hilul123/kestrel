package dev.kestrel.neoforge;

import com.mojang.logging.LogUtils;
import dev.kestrel.neoforge.server.KestrelConfig;
import dev.kestrel.neoforge.server.ServerFixes;
import dev.kestrel.neoforge.server.ServerProfiler;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * Kestrel's part that runs on both sides: on a dedicated server (and the singleplayer server)
 * it adds the tick profiler ({@code /kestrel profile}) and switchable fixes such as the far-mob AI throttle. The client-only part is {@link KestrelMod}.
 */
@Mod(KestrelCommon.MODID)
public final class KestrelCommon {
    public static final String MODID = "kestrel";
    public static final Logger LOG = LogUtils.getLogger();

    public KestrelCommon(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, KestrelConfig.SPEC);
        modBus.addListener(ModConfigEvent.Loading.class, e -> ServerFixes.configChanged());
        modBus.addListener(ModConfigEvent.Reloading.class, e -> ServerFixes.configChanged());
        ServerProfiler.register(NeoForge.EVENT_BUS);
        ServerFixes.register(NeoForge.EVENT_BUS);
        dev.kestrel.neoforge.server.ServerInfo.registerModBus(modBus);
        dev.kestrel.neoforge.server.ServerInfo.register(NeoForge.EVENT_BUS);
    }
}
