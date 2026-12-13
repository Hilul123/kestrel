package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.neoforge.server.ChunkEdges;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** See ChunkEdges: a fluid next to a chunk that isn't ready yet retries its tick instead of stopping the server. */
@Mixin(FlowingFluid.class)
public abstract class FluidEdgeMixin {
    @Inject(method = "tick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/material/FluidState;)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private void kestrel$waitForNeighbours(Level level, BlockPos pos, FluidState state, CallbackInfo ci) {
        FlowingFluid self = (FlowingFluid) (Object) this;
        if (ChunkEdges.fluidMustWait(level, pos.getX(), pos.getZ(), 5)) {
            level.scheduleTick(pos, self, self.getTickDelay(level));
            ci.cancel();
        }
    }
}
