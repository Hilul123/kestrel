package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.neoforge.server.WorldgenProfiler;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Times the one-at-a-time world generation queue while profiling, to show how busy it is. */
@Mixin(ChunkMap.class)
public abstract class WorldgenQueueMixin {
    @Inject(method = "applyStep", at = @At("HEAD"), require = 0)
    private void kestrel$start(CallbackInfoReturnable<?> cir) {
        if (WorldgenProfiler.busyActive()) WorldgenProfiler.queueStart();
    }

    @Inject(method = "applyStep", at = @At("RETURN"), require = 0)
    private void kestrel$end(CallbackInfoReturnable<?> cir) {
        if (WorldgenProfiler.busyActive()) WorldgenProfiler.queueEnd();
    }
}
