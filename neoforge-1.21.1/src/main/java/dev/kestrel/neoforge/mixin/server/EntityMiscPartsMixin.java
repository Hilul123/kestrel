package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.EntityParts;
import dev.kestrel.neoforge.server.EntityParts.Part;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Times water/lava checks of all entities while a profile runs. */
@Mixin(Entity.class)
abstract class EntityMiscPartsMixin {
    @WrapOperation(method = "baseTick", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;updateInWaterStateAndDoFluidPushing()Z"))
    private boolean kestrel$fluids(Entity e, Operation<Boolean> op) {
        if (!EntityParts.on() || e.level().isClientSide()) return op.call(e);
        long t = System.nanoTime();
        boolean r = op.call(e);
        EntityParts.add(Part.FLUIDS, System.nanoTime() - t);
        return r;
    }
}
