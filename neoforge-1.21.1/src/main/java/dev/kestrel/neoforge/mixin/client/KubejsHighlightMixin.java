package dev.kestrel.neoforge.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.client.RenderFixes;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** KubeJS: skip the highlight buffer clears and depth copy while nothing is highlighted (see RenderFixes). */
@Pseudo
@Mixin(targets = "dev.latvian.mods.kubejs.client.KubeJSClientEventHandler", remap = false)
public abstract class KubejsHighlightMixin {
    @WrapMethod(method = "worldRender", remap = false)
    private static void kestrel$idle(RenderLevelStageEvent event, Operation<Void> original) {
        if (RenderFixes.kubejsSkip(event)) return;
        original.call(event);
    }
}
