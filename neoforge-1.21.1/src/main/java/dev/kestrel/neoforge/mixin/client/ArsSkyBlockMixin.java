package dev.kestrel.neoforge.mixin.client;

import dev.kestrel.neoforge.client.RenderFixes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Ars Nouveau: note when a sky block is drawn, so the sky texture is kept up to date. */
@Pseudo
@Mixin(targets = "com.hollingsworth.arsnouveau.client.renderer.tile.SkyBlockRenderer", remap = false)
public abstract class ArsSkyBlockMixin {
    @Inject(method = "renderCube", at = @At("HEAD"), remap = false)
    private void kestrel$drawn(CallbackInfo ci) {
        RenderFixes.arsSkyBlockDrawn();
    }
}
