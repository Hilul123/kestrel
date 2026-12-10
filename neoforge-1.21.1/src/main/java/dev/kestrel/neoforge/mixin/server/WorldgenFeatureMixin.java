package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.core.profile.WorldgenReport.Kind;
import dev.kestrel.neoforge.server.WorldgenProfiler;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Times each placed feature (trees, ores, rocks...) during world generation while profiling. */
@Mixin(PlacedFeature.class)
public abstract class WorldgenFeatureMixin implements WorldgenProfiler.Named {
    @Unique
    private volatile String kestrel$name;

    @Override
    public String kestrel$name() {
        String n = kestrel$name;
        if (n == null) kestrel$name = n = WorldgenProfiler.featureKey((PlacedFeature) (Object) this);
        return n;
    }

    @Inject(method = "placeWithBiomeCheck", at = @At("HEAD"), require = 0)
    private void kestrel$start(CallbackInfoReturnable<Boolean> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "placeWithBiomeCheck", at = @At("RETURN"), require = 0)
    private void kestrel$end(CallbackInfoReturnable<Boolean> cir) {
        if (WorldgenProfiler.active())
            WorldgenProfiler.end(Kind.FEATURE, kestrel$name());
    }
}
