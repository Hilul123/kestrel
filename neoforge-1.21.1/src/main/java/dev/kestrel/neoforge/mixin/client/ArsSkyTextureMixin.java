package dev.kestrel.neoforge.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.client.RenderFixes;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Ars Nouveau: only re-render the sky texture while a sky block is on screen. See {@link RenderFixes}. */
@Pseudo
@Mixin(targets = "com.hollingsworth.arsnouveau.client.SkyTextureHandler", remap = false)
public abstract class ArsSkyTextureMixin {
    @WrapMethod(method = "renderSky", remap = false)
    private static void kestrel$renderSky(RenderLevelStageEvent event, Operation<Void> original) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY && !RenderFixes.arsSkyNeeded()) return;
        original.call(event);
    }
}
