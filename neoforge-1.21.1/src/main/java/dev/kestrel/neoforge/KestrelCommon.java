package dev.kestrel.neoforge;

import com.mojang.logging.LogUtils;
import dev.kestrel.neoforge.server.ServerProfiler;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * Kestrel's part that runs on both sides: on a dedicated server (and the singleplayer server)
 * it adds the tick profiler ({@code /kestrel profile}). The client-only part is {@link KestrelMod}.
 */
@Mod(KestrelCommon.MODID)
public final class KestrelCommon {
    public static final String MODID = "kestrel";
    public static final Logger LOG = LogUtils.getLogger();

    public KestrelCommon(IEventBus modBus) {
        ServerProfiler.register(NeoForge.EVENT_BUS);
    }
}
