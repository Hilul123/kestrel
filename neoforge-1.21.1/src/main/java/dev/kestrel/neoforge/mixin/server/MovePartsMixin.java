package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.EntityParts;
import dev.kestrel.neoforge.server.EntityParts.Part;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Splits Entity.move while a profile runs: collision shape search, and checking the blocks an entity touches. */
@Mixin(Entity.class)
abstract class MovePartsMixin {
    @WrapOperation(method = "move", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 kestrel$collide(Entity e, Vec3 v, Operation<Vec3> op) {
        if (!EntityParts.on() || e.level().isClientSide()) return op.call(e, v);
        long t = System.nanoTime();
        Vec3 r = op.call(e, v);
        EntityParts.add(Part.COLLIDE, System.nanoTime() - t);
        return r;
    }

    @WrapOperation(method = "move", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;tryCheckInsideBlocks()V"))
    private void kestrel$inside(Entity e, Operation<Void> op) {
        if (!EntityParts.on() || e.level().isClientSide()) { op.call(e); return; }
        long t = System.nanoTime();
        op.call(e);
        EntityParts.add(Part.INSIDE_BLOCKS, System.nanoTime() - t);
    }

    @WrapOperation(method = "move", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;checkInsideBlocks()V"))
    private void kestrel$inside2(Entity e, Operation<Void> op) {
        if (!EntityParts.on() || e.level().isClientSide()) { op.call(e); return; }
        long t = System.nanoTime();
        op.call(e);
        EntityParts.add(Part.INSIDE_BLOCKS, System.nanoTime() - t);
    }
}
