package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.EntityParts;
import dev.kestrel.neoforge.server.EntityParts.Part;
import net.minecraft.world.entity.ExperienceOrb;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Times XP orbs looking for orbs to merge with while a profile runs. */
@Mixin(ExperienceOrb.class)
abstract class XpMergePartsMixin {
    @WrapOperation(method = "tick", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ExperienceOrb;scanForEntities()V"))
    private void kestrel$merge(ExperienceOrb e, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(e); return; }
        long t = System.nanoTime();
        op.call(e);
        EntityParts.add(Part.XP_MERGE, System.nanoTime() - t);
    }
}
