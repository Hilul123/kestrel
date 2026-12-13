package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.server.ModFixes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

import java.util.List;
import java.util.function.Predicate;

/** Relics: gather a mob's relic stacks once per tick instead of on every lookup (roller skate checks run several times per tick). */
@Pseudo
@Mixin(targets = "it.hurts.sskirillss.relics.api.relic_containers.RelicContainer", remap = false)
public abstract class RelicsLocateMixin {
    @WrapMethod(method = "locate(Lnet/minecraft/world/entity/LivingEntity;Ljava/lang/Iterable;Ljava/util/function/Predicate;)Ljava/util/List;", remap = false)
    private static List<?> kestrel$locate(LivingEntity entity, Iterable<?> containers, Predicate<ItemStack> filter,
                                          Operation<List<?>> original) {
        return ModFixes.relicsLocate(entity, containers, filter, original);
    }
}
