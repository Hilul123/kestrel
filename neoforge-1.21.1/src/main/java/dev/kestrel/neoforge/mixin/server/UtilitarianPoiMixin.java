package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.kestrel.neoforge.server.ModFixes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Optional;

/**
 * Utilitarian: its sound muffler check (run for every sound) reads point-of-interest data from disk on the
 * server thread when the search area reaches into chunks that aren't loaded. Kestrel skips those chunks.
 */
@Pseudo
@Mixin(targets = "cy.jdkdigital.utilitarian.util.Helper", remap = false)
public abstract class UtilitarianPoiMixin {
    @WrapOperation(method = "anyPoiIn", remap = false,
            at = @At(value = "INVOKE", remap = false,
                    target = "Lnet/minecraft/world/entity/ai/village/poi/PoiManager;getOrLoad(J)Ljava/util/Optional;"))
    private static Optional<?> kestrel$loadedOnly(PoiManager poi, long section, Operation<Optional<?>> original,
                                                  @Local(argsOnly = true) ServerLevel level) {
        if (ModFixes.skipUnloadedPoi(level, section)) return Optional.empty();
        return original.call(poi, section);
    }
}
