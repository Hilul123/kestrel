package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.neoforge.server.ServerProfiler;
import dev.kestrel.neoforge.server.ServerProfiler.WorldPart;
import net.minecraft.server.level.ServerChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.BooleanSupplier;

/**
 * Times the chunk system's main-thread work while {@code /kestrel profile} runs: chunk upkeep
 * (loading, unloading, saving), spawning and random ticks, and chunk tasks (finishing chunks
 * that were loaded or generated). A single flag check otherwise.
 */
@Mixin(ServerChunkCache.class)
public abstract class ChunkCacheMixin {
    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At("HEAD"), require = 0)
    private void kestrel$tickStart(BooleanSupplier hasTime, boolean tickChunks, CallbackInfo ci) {
        if (ServerProfiler.timing()) ServerProfiler.worldStart(WorldPart.CHUNK_UPKEEP);
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At("RETURN"), require = 0)
    private void kestrel$tickEnd(BooleanSupplier hasTime, boolean tickChunks, CallbackInfo ci) {
        if (ServerProfiler.timing()) ServerProfiler.worldEnd(WorldPart.CHUNK_UPKEEP);
    }

    @Inject(method = "tickChunks()V", at = @At("HEAD"), require = 0)
    private void kestrel$chunksStart(CallbackInfo ci) {
        if (ServerProfiler.timing()) ServerProfiler.worldStart(WorldPart.SPAWNING);
    }

    @Inject(method = "tickChunks()V", at = @At("RETURN"), require = 0)
    private void kestrel$chunksEnd(CallbackInfo ci) {
        if (ServerProfiler.timing()) ServerProfiler.worldEnd(WorldPart.SPAWNING);
    }

    @Inject(method = "pollTask()Z", at = @At("HEAD"), require = 0)
    private void kestrel$taskStart(CallbackInfoReturnable<Boolean> cir) {
        if (ServerProfiler.timing()) ServerProfiler.worldStart(WorldPart.CHUNK_TASKS);
    }

    @Inject(method = "pollTask()Z", at = @At("RETURN"), require = 0)
    private void kestrel$taskEnd(CallbackInfoReturnable<Boolean> cir) {
        if (ServerProfiler.timing()) ServerProfiler.worldEnd(WorldPart.CHUNK_TASKS);
    }
}
