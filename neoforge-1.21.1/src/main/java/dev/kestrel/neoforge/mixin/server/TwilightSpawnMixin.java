package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.server.ModFixes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.StructureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

import java.util.List;

/** Twilight Forest spawn check: chunks known to have no TF landmark answer "no special list" at once. */
@Pseudo
@Mixin(targets = "twilightforest.events.EntityEvents", remap = false)
public abstract class TwilightSpawnMixin {
    @WrapMethod(method = "gatherPotentialSpawns", remap = false)
    private static List<?> kestrel$cached(StructureManager structures, MobCategory category, BlockPos pos, Operation<List<?>> original) {
        if (ModFixes.tfNoLandmark(structures, pos)) return null;
        return original.call(structures, category, pos);
    }
}
