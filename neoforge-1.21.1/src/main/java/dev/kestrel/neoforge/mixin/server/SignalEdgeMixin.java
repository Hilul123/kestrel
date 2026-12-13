package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.ChunkEdges;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** See ChunkEdges: comparator updates from block entities don't load (and wait for) neighbouring chunks. */
@Mixin(Level.class)
public abstract class SignalEdgeMixin {
    @WrapOperation(method = "updateNeighbourForOutputSignal", require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState kestrel$loadedOnly(Level level, BlockPos pos, Operation<BlockState> original) {
        if (ChunkEdges.signalSkip(level, pos.getX(), pos.getZ())) return Blocks.AIR.defaultBlockState();
        return original.call(level, pos);
    }
}
