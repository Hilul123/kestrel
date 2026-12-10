package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.neoforge.server.ParallelWorldgen;
import net.minecraft.server.level.DistanceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Vanilla's "player ticket throttler" lets only 4 chunks around players be loading or generating
 * at once, which leaves most cores idle once generation steps run in parallel. Kestrel raises
 * that limit when parallel world generation is on.
 */
@Mixin(DistanceManager.class)
public abstract class ChunkLoadLimitMixin {
    @ModifyConstant(method = "<init>", constant = @Constant(intValue = 4), require = 0)
    private int kestrel$maxConcurrentChunks(int vanilla) {
        return ParallelWorldgen.concurrentChunkLoads(vanilla);
    }
}
