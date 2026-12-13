package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.server.ModFixes;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

import java.util.function.BiConsumer;

/**
 * XyCraft: each of its 27 "systems" runs a listener before and after every level tick, in every dimension,
 * even when it has nothing to do (no override, or no machines of that kind in the level). Kestrel skips only
 * those calls that provably do nothing; see ModFixes.xycraftSkip.
 */
@Pseudo
@Mixin(targets = "tv.soaryn.xycraft.core.content.systems.LevelSystemBase", remap = false)
public abstract class XycraftSystemMixin {
    @WrapMethod(method = "tick", remap = false)
    private void kestrel$skipIdle(LevelTickEvent event, String header, BiConsumer<?, ?> consumer, Operation<Void> original) {
        if (ModFixes.xycraftSkip(this, event, header)) return;
        original.call(event, header, consumer);
    }
}
