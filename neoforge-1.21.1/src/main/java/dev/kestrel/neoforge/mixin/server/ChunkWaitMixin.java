package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.neoforge.server.ServerProfiler;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * While measuring: how long the server thread waits when something asks for a chunk that isn't
 * ready yet (the server thread then blocks until it is generated or loaded).
 */
@Mixin(ServerChunkCache.class)
public abstract class ChunkWaitMixin {
    @Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            at = @At("HEAD"), require = 0)
    private void kestrel$start(CallbackInfoReturnable<ChunkAccess> cir) {
        if (ServerProfiler.active()) ServerProfiler.chunkWaitStart();
    }

    @Inject(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            at = @At("RETURN"), require = 0)
    private void kestrel$end(CallbackInfoReturnable<ChunkAccess> cir) {
        if (ServerProfiler.active()) ServerProfiler.chunkWaitEnd();
    }
}
