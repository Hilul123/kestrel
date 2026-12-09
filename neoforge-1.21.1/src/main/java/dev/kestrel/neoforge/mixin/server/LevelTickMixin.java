package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.ServerProfiler;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/** Times block entity and entity ticks per mod while {@code /kestrel profile} runs; a single flag check otherwise. */
@Mixin(Level.class)
public abstract class LevelTickMixin {
    @WrapOperation(method = "tickBlockEntities", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V"))
    private void kestrel$timeBlockEntity(TickingBlockEntity ticker, Operation<Void> original) {
        if (!ServerProfiler.active()) {
            original.call(ticker);
            return;
        }
        long start = System.nanoTime();
        try {
            original.call(ticker);
        } finally {
            ServerProfiler.blockEntity(ticker.getType(), System.nanoTime() - start);
        }
    }

    @Inject(method = "guardEntityTick", at = @At("HEAD"), require = 0)
    private <T extends Entity> void kestrel$entityStart(Consumer<T> tick, T entity, CallbackInfo ci) {
        if (ServerProfiler.active()) ServerProfiler.entityStart();
    }

    @Inject(method = "guardEntityTick", at = @At("RETURN"), require = 0)
    private <T extends Entity> void kestrel$entityEnd(Consumer<T> tick, T entity, CallbackInfo ci) {
        if (ServerProfiler.active()) ServerProfiler.entityEnd(entity.getType());
    }
}
