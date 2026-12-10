package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.neoforge.server.Factories;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** While the factory check runs: counts blocks replaced by different blocks (quarries, farms, breakers). One flag check otherwise. */
@Mixin(LevelChunk.class)
abstract class BlockChangeMixin {
    @Inject(method = "setBlockState", at = @At("HEAD"), require = 0)
    private void kestrel$blockChange(BlockPos pos, BlockState state, boolean isMoving, CallbackInfoReturnable<BlockState> cir) {
        if (Factories.watchingBlocks()) Factories.blockChanged((LevelChunk) (Object) this, pos, state);
    }
}
