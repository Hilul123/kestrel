package dev.kestrel.neoforge.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.kestrel.neoforge.client.RenderFixes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

/** MFFS: skip clearing and compositing the projector glitch texture while nothing was drawn into it. */
@Pseudo
@Mixin(targets = "dev.su5ed.mffs.render.RenderPostProcessor", remap = false)
public abstract class MffsGlitchMixin {
    @Shadow(remap = false)
    static RenderTarget glitchRenderTarget;

    @WrapMethod(method = "prepareRender", remap = false)
    private static void kestrel$prepare(Operation<Void> original) {
        RenderFixes.mffsTarget = glitchRenderTarget;
        if (RenderFixes.mffsGlitch && !RenderFixes.mffsDirty) return; // still empty from the last clear
        RenderFixes.mffsClearing = true;
        try {
            original.call();
        } finally {
            RenderFixes.mffsClearing = false;
            RenderFixes.mffsDirty = false;
        }
    }

    @WrapMethod(method = "process(I)V", remap = false)
    private static void kestrel$process(int ticks, Operation<Void> original) {
        if (RenderFixes.mffsGlitch && !RenderFixes.mffsDirty && RenderFixes.mffsTarget == glitchRenderTarget) return; // nothing to show
        original.call(ticks);
    }
}
