package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.EntityParts;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Times each AI goal's checks (canUse / canContinueToUse) and work (start / tick / stop) per goal class while a profile runs. */
@Mixin(GoalSelector.class)
abstract class GoalTimingMixin {
    @WrapOperation(method = "tick", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/goal/WrappedGoal;canUse()Z"))
    private boolean kestrel$canUse(WrappedGoal g, Operation<Boolean> op) {
        if (!EntityParts.on()) return op.call(g);
        long t = System.nanoTime();
        boolean r = op.call(g);
        EntityParts.goal(g.getGoal().getClass(), System.nanoTime() - t);
        return r;
    }

    @WrapOperation(method = "tick", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/goal/WrappedGoal;canContinueToUse()Z"))
    private boolean kestrel$canContinue(WrappedGoal g, Operation<Boolean> op) {
        if (!EntityParts.on()) return op.call(g);
        long t = System.nanoTime();
        boolean r = op.call(g);
        EntityParts.goal(g.getGoal().getClass(), System.nanoTime() - t);
        return r;
    }

    @WrapOperation(method = "tick", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/goal/WrappedGoal;start()V"))
    private void kestrel$start(WrappedGoal g, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(g); return; }
        long t = System.nanoTime();
        op.call(g);
        EntityParts.goal(g.getGoal().getClass(), System.nanoTime() - t);
    }

    @WrapOperation(method = "tick", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/goal/WrappedGoal;stop()V"))
    private void kestrel$stop(WrappedGoal g, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(g); return; }
        long t = System.nanoTime();
        op.call(g);
        EntityParts.goal(g.getGoal().getClass(), System.nanoTime() - t);
    }

    @WrapOperation(method = "tickRunningGoals", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/goal/WrappedGoal;tick()V"))
    private void kestrel$tick(WrappedGoal g, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(g); return; }
        long t = System.nanoTime();
        op.call(g);
        EntityParts.goal(g.getGoal().getClass(), System.nanoTime() - t);
    }
}
