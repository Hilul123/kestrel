package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.EntityParts;
import dev.kestrel.neoforge.server.EntityParts.Part;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.JumpControl;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.ai.sensing.Sensing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Times the parts of a mob's AI step while a profile runs. */
@Mixin(Mob.class)
abstract class MobPartsMixin {
    @WrapOperation(method = "serverAiStep", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/sensing/Sensing;tick()V"))
    private void kestrel$sensing(Sensing s, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(s); return; }
        long t = System.nanoTime();
        op.call(s);
        EntityParts.add(Part.SENSING, System.nanoTime() - t);
    }

    @WrapOperation(method = "serverAiStep", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/goal/GoalSelector;tick()V"))
    private void kestrel$goals(GoalSelector g, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(g); return; }
        long t = System.nanoTime();
        op.call(g);
        EntityParts.add(g == ((Mob) (Object) this).targetSelector ? Part.TARGET_GOALS : Part.GOALS, System.nanoTime() - t);
    }

    @WrapOperation(method = "serverAiStep", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/goal/GoalSelector;tickRunningGoals(Z)V"))
    private void kestrel$runningGoals(GoalSelector g, boolean everyTick, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(g, everyTick); return; }
        long t = System.nanoTime();
        op.call(g, everyTick);
        EntityParts.add(g == ((Mob) (Object) this).targetSelector ? Part.TARGET_GOALS : Part.GOALS, System.nanoTime() - t);
    }

    @WrapOperation(method = "serverAiStep", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/navigation/PathNavigation;tick()V"))
    private void kestrel$navigation(PathNavigation n, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(n); return; }
        long t = System.nanoTime();
        op.call(n);
        EntityParts.add(Part.NAVIGATION, System.nanoTime() - t);
    }

    @WrapOperation(method = "serverAiStep", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Mob;customServerAiStep()V"))
    private void kestrel$brain(Mob m, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(m); return; }
        long t = System.nanoTime();
        op.call(m);
        EntityParts.add(Part.BRAIN, System.nanoTime() - t);
    }

    @WrapOperation(method = "serverAiStep", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/control/MoveControl;tick()V"))
    private void kestrel$move(MoveControl c, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(c); return; }
        long t = System.nanoTime();
        op.call(c);
        EntityParts.add(Part.CONTROLS, System.nanoTime() - t);
    }

    @WrapOperation(method = "serverAiStep", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/control/LookControl;tick()V"))
    private void kestrel$look(LookControl c, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(c); return; }
        long t = System.nanoTime();
        op.call(c);
        EntityParts.add(Part.CONTROLS, System.nanoTime() - t);
    }

    @WrapOperation(method = "serverAiStep", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/control/JumpControl;tick()V"))
    private void kestrel$jump(JumpControl c, Operation<Void> op) {
        if (!EntityParts.on()) { op.call(c); return; }
        long t = System.nanoTime();
        op.call(c);
        EntityParts.add(Part.CONTROLS, System.nanoTime() - t);
    }
}
