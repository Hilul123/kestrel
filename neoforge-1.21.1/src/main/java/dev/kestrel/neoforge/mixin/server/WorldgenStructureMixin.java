package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.core.profile.WorldgenReport.Kind;
import dev.kestrel.neoforge.server.WorldgenProfiler;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Times structure layout (finding where a structure fits and building its piece list) while profiling. */
@Mixin(Structure.class)
public abstract class WorldgenStructureMixin implements WorldgenProfiler.Named {
    @Unique
    private volatile String kestrel$name;

    @Override
    public String kestrel$name() {
        String n = kestrel$name;
        if (n == null) kestrel$name = n = WorldgenProfiler.structureKey((Structure) (Object) this);
        return n;
    }

    @Inject(method = "generate", at = @At("HEAD"), require = 0)
    private void kestrel$start(CallbackInfoReturnable<StructureStart> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "generate", at = @At("RETURN"), require = 0)
    private void kestrel$end(CallbackInfoReturnable<StructureStart> cir) {
        if (WorldgenProfiler.active())
            WorldgenProfiler.end(Kind.STRUCTURE_LAYOUT, kestrel$name());
    }
}
