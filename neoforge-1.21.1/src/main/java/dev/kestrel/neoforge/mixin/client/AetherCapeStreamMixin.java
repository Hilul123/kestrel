package dev.kestrel.neoforge.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.ModFixes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Spliterator;
import java.util.stream.Stream;

/**
 * Aether: the cape check runs for every player model lookup (several times a frame) and asks for
 * the first slot through a parallel stream, which hands the work to the shared thread pool and wakes
 * its threads each time. Asking for the first element of a sequential stream gives the same answer.
 */
@Pseudo
@Mixin(targets = "com.aetherteam.aether.mixin.AetherMixinHooks", remap = false)
public abstract class AetherCapeStreamMixin {
    @WrapOperation(method = "isCapeVisible", remap = false,
            at = @At(value = "INVOKE", target = "Ljava/util/stream/StreamSupport;stream(Ljava/util/Spliterator;Z)Ljava/util/stream/Stream;"))
    private static Stream<?> kestrel$sequential(Spliterator<?> split, boolean parallel, Operation<Stream<?>> original) {
        return original.call(split, parallel && !ModFixes.aetherSequentialCape);
    }
}
