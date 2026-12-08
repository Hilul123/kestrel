package dev.kestrel.neoforge.mixin.jei;

import dev.kestrel.neoforge.jei.JeiSearchCache;
import mezz.jei.gui.search.ElementSearch;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** JEI has finished building its search index: save what Kestrel learned, off the game thread. */
@Mixin(value = ElementSearch.class, remap = false)
public abstract class ElementSearchMixin {
    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void kestrel$searchBuilt(CallbackInfo ci) {
        JeiSearchCache.buildFinished();
    }
}
