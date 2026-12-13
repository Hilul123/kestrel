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
 * server thread when the search area reaches into sections whose POI data isn't in memory. Kestrel only looks at
 * POI data that is already in memory (every loaded chunk's is), so a muffler in a loaded chunk is still found.
 */
@Pseudo
@Mixin(targets = "cy.jdkdigital.utilitarian.util.Helper", remap = false)
public abstract class UtilitarianPoiMixin {
    @WrapOperation(method = "anyPoiIn", remap = false,
            at = @At(value = "INVOKE", remap = false,
                    target = "Lnet/minecraft/world/entity/ai/village/poi/PoiManager;getOrLoad(J)Ljava/util/Optional;"))
    private static Optional<?> kestrel$loadedOnly(PoiManager poi, long section, Operation<Optional<?>> original,
                                                  @Local(argsOnly = true) ServerLevel level) {
        if (ModFixes.utilitarianLoadedOnly) {
            try {
                Optional<?> inMemory = ((SectionStorageAccessor) (Object) poi).kestrel$storage().get(section);
                if (inMemory != null) return inMemory;
                ModFixes.poiSkipped++;
                return Optional.empty();
            } catch (Throwable t) {
                // accessor missing: fall back to the loaded-chunk check
                if (ModFixes.skipUnloadedPoi(level, section)) return Optional.empty();
            }
        }
        return original.call(poi, section);
    }
}
