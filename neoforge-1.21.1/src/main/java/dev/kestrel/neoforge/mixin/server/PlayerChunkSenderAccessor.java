package dev.kestrel.neoforge.mixin.server;

import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.network.PlayerChunkSender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only view of how chunk sending to one player is going, for {@code /kestrel profile}. */
@Mixin(PlayerChunkSender.class)
public interface PlayerChunkSenderAccessor {
    @Accessor("pendingChunks")
    LongSet kestrel$pendingChunks();

    @Accessor("desiredChunksPerTick")
    float kestrel$desiredChunksPerTick();

    @Accessor("unacknowledgedBatches")
    int kestrel$unacknowledgedBatches();
}
