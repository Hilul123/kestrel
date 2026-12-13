package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.ChunkSaving;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Vanilla saves up to 20 changed chunks per tick "while there is time left", but one ATM10 chunk can take
 * several ms to write, so the last save often pushes the tick over 50 ms. Kestrel gives these early saves a
 * small time budget per tick; the rest are saved in later ticks, when they unload, or at autosave, as before.
 */
@Mixin(ChunkMap.class)
public abstract class EagerSaveMixin {
    @WrapOperation(method = "processUnloads", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkMap;saveChunkIfNeeded(Lnet/minecraft/server/level/ChunkHolder;)Z"))
    private boolean kestrel$budgetedSave(ChunkMap map, ChunkHolder holder, Operation<Boolean> original) {
        if (!ChunkSaving.mayEagerSave()) return true; // counts as one of the 20 so the loop ends quickly; the chunk is saved later
        long start = System.nanoTime();
        boolean saved = original.call(map, holder);
        ChunkSaving.spent(System.nanoTime() - start, saved);
        return saved;
    }
}
