package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.core.profile.WorldgenReport.Kind;
import dev.kestrel.neoforge.server.WorldgenProfiler;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Times placing a structure's blocks into a chunk while profiling. */
@Mixin(StructureStart.class)
public abstract class WorldgenStructureStartMixin {
    @Shadow
    public abstract Structure getStructure();

    @Inject(method = "placeInChunk", at = @At("HEAD"), require = 0)
    private void kestrel$start(CallbackInfo ci) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "placeInChunk", at = @At("RETURN"), require = 0)
    private void kestrel$end(CallbackInfo ci) {
        if (WorldgenProfiler.active())
            WorldgenProfiler.end(Kind.STRUCTURE_PLACE, ((WorldgenProfiler.Named) getStructure()).kestrel$name());
    }
}
