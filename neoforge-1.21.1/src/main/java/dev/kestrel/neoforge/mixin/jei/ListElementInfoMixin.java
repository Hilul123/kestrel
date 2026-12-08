package dev.kestrel.neoforge.mixin.jei;

import dev.kestrel.neoforge.jei.JeiSearchCache;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.common.config.IIngredientFilterConfig;
import mezz.jei.gui.ingredients.ListElementInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/**
 * JEI asks every ingredient for its tooltip text to build the tooltip search index; for
 * tens of thousands of items that is most of "Building ingredient filter". The answers are
 * served from Kestrel's cache when it has them, and recorded when it doesn't.
 */
@Mixin(value = ListElementInfo.class, remap = false)
public abstract class ListElementInfoMixin {
    @Inject(method = "getTooltipStrings", at = @At("HEAD"), cancellable = true, require = 0)
    private void kestrel$cachedTooltip(IIngredientFilterConfig config, IIngredientManager manager,
                                       CallbackInfoReturnable<Set<String>> cir) {
        Set<String> cached = JeiSearchCache.lookup((ListElementInfo<?>) (Object) this, manager);
        if (cached != null) cir.setReturnValue(cached);
        else JeiSearchCache.missStarted();
    }

    @Inject(method = "getTooltipStrings", at = @At("RETURN"), require = 0)
    private void kestrel$recordTooltip(IIngredientFilterConfig config, IIngredientManager manager,
                                       CallbackInfoReturnable<Set<String>> cir) {
        JeiSearchCache.record((ListElementInfo<?>) (Object) this, manager, cir.getReturnValue());
    }
}
