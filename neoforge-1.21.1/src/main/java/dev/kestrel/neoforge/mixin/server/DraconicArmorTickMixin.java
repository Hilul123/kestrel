package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.server.ModFixes;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Draconic Evolution: skip the 10-tick armor attribute refresh for mobs where it would change nothing. */
@Pseudo
@Mixin(targets = "com.brandon3055.draconicevolution.handlers.EntityAttributeHandler", remap = false)
public abstract class DraconicArmorTickMixin {
    @WrapMethod(method = "updateEntity(Lnet/minecraft/world/entity/LivingEntity;Ljava/lang/Object;)V", remap = false)
    private void kestrel$update(LivingEntity entity, Object abilities, Operation<Void> original) {
        if (!ModFixes.draconicSkipUpdate(entity, abilities)) original.call(entity, abilities);
    }
}
