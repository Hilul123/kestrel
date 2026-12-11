package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.EntityParts;
import dev.kestrel.neoforge.server.EntityParts.Part;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Times item entities looking for neighbours to merge with while a profile runs. */
@Mixin(ItemEntity.class)
abstract class ItemMergePartsMixin {
    @WrapOperation(method = "tick", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/ItemEntity;mergeWithNeighbours()V"))
    private void kestrel$merge(ItemEntity e, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(e); return; }
        long t = System.nanoTime();
        op.call(e);
        EntityParts.add(Part.ITEM_MERGE, System.nanoTime() - t);
    }
}
