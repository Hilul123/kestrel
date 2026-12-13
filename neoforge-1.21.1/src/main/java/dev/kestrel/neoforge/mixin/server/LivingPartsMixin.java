package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.EntityParts;
import dev.kestrel.neoforge.server.EntityParts.Part;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Times movement/collisions and entity pushing of living entities while a profile runs. */
@Mixin(LivingEntity.class)
abstract class LivingPartsMixin {
    @WrapOperation(method = "aiStep", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;travel(Lnet/minecraft/world/phys/Vec3;)V"))
    private void kestrel$travel(LivingEntity e, Vec3 v, Operation<Void> op) {
        if (!EntityParts.on() || e.level().isClientSide()) { op.call(e, v); return; }
        long t = System.nanoTime();
        op.call(e, v);
        EntityParts.add(Part.TRAVEL, System.nanoTime() - t);
    }

    @WrapOperation(method = "aiStep", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;pushEntities()V"))
    private void kestrel$push(LivingEntity e, Operation<Void> op) {
        if (!EntityParts.on() || e.level().isClientSide()) { op.call(e); return; }
        long t = System.nanoTime();
        op.call(e);
        EntityParts.add(Part.PUSH, System.nanoTime() - t);
    }
}
