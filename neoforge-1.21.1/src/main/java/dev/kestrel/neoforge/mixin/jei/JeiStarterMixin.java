package dev.kestrel.neoforge.mixin.jei;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.jei.JeiBackgroundStart;
import mezz.jei.library.startup.JeiStarter;
import org.spongepowered.asm.mixin.Mixin;

/** See JeiBackgroundStart (experimental, off by default). */
@Mixin(value = JeiStarter.class, remap = false)
public abstract class JeiStarterMixin {
    @WrapMethod(method = "start", remap = false)
    private void kestrel$start(Operation<Void> original) {
        JeiBackgroundStart.start(() -> original.call());
    }

    @WrapMethod(method = "stop", remap = false)
    private void kestrel$stop(Operation<Void> original) {
        JeiBackgroundStart.beforeStop();
        original.call();
    }
}
