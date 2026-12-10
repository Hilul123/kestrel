package dev.kestrel.neoforge.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.client.RenderFixes;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Reliquified Artifacts: check the night vision goggles once per tick instead of on every fog event. */
@Pseudo
@Mixin(targets = "it.hurts.shatterbyte.reliquified_artifacts.items.hat.NightVisionGogglesItem$ClientEvents", remap = false)
public abstract class ReliquifiedGoggleFogMixin {
    @WrapMethod(method = "onRenderFog", remap = false)
    private static void kestrel$fog(ViewportEvent.RenderFog event, Operation<Void> original) {
        if (!(event.getCamera().getEntity() instanceof Player player)) {
            original.call(event);
            return;
        }
        long time = player.level().getGameTime();
        if (!RenderFixes.goggleFogNeeded(player, time)) return;
        boolean before = event.isCanceled();
        original.call(event);
        RenderFixes.goggleFogResult(player, time, before, event.isCanceled());
    }
}
