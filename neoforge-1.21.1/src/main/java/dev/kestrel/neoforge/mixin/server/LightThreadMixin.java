package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.neoforge.server.WorldgenProfiler;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Times the light thread while profiling, to show how busy it is. */
@Mixin(ThreadedLevelLightEngine.class)
public abstract class LightThreadMixin {
    @Inject(method = "runUpdate", at = @At("HEAD"), require = 0)
    private void kestrel$start(CallbackInfo ci) {
        if (WorldgenProfiler.busyActive()) WorldgenProfiler.lightStart();
    }

    @Inject(method = "runUpdate", at = @At("RETURN"), require = 0)
    private void kestrel$end(CallbackInfo ci) {
        if (WorldgenProfiler.busyActive()) WorldgenProfiler.lightEnd();
    }
}
