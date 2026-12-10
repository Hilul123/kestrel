package dev.kestrel.neoforge.mixin.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.kestrel.neoforge.client.RenderFixes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Notes writes into texture targets other mods' fixes care about (MFFS glitch texture). */
@Mixin(RenderTarget.class)
public abstract class RenderTargetWriteMixin {
    @Inject(method = "bindWrite", at = @At("HEAD"))
    private void kestrel$bindWrite(boolean setViewport, CallbackInfo ci) {
        RenderFixes.boundForWrite(this);
    }
}
