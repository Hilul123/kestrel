package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.neoforge.server.MobAi;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Far-mob AI throttle: skips a mob's AI step (goals, pathfinding, brain) when {@link MobAi} says so. */
@Mixin(Mob.class)
public abstract class MobAiMixin {
    @Inject(method = "serverAiStep", at = @At("HEAD"), cancellable = true, require = 0)
    private void kestrel$throttle(CallbackInfo ci) {
        if (MobAi.skip((Mob) (Object) this)) ci.cancel();
    }
}
