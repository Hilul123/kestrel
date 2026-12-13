package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.Factories;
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
        boolean profile = ServerProfiler.timing(), machines = Factories.recording();
        if (!profile && !machines) {
            original.call(ticker);
            return;
        }
        if (machines) Factories.tickStart((Level) (Object) this, ticker);
        long started = machines ? System.nanoTime() : 0;
        if (profile) ServerProfiler.blockEntityStart();
        try {
            original.call(ticker);
        } finally {
            if (profile) ServerProfiler.blockEntityEnd(ticker.getType());
            if (machines) Factories.record((Level) (Object) this, ticker, System.nanoTime() - started);
            if (machines) Factories.tickEnd();
        }
    }

    @Inject(method = "guardEntityTick", at = @At("HEAD"), require = 0)
    private <T extends Entity> void kestrel$entityStart(Consumer<T> tick, T entity, CallbackInfo ci) {
        if (ServerProfiler.timing()) ServerProfiler.entityStart();
    }

    @Inject(method = "guardEntityTick", at = @At("RETURN"), require = 0)
    private <T extends Entity> void kestrel$entityEnd(Consumer<T> tick, T entity, CallbackInfo ci) {
        if (ServerProfiler.timing()) ServerProfiler.entityEnd(entity.getType());
    }
}
