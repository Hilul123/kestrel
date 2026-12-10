package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.server.ParallelWorldgen;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import org.spongepowered.asm.mixin.Mixin;

import java.util.concurrent.CompletableFuture;

/**
 * Vanilla runs every generation step one chunk at a time on a single queue, except terrain
 * noise and biomes, which it already hands to the worker pool. These steps only write into
 * their own chunk, so Kestrel hands them to the worker pool the same way: structure starts,
 * surface and carvers. Features (trees, ores, structure blocks) also write into neighbouring
 * chunks, so they run in parallel only when switched on, and only for chunks whose areas don't
 * touch. Switchable with {@code /kestrel worldgen on|off} and {@code /kestrel worldgen features on|off}.
 */
@Mixin(ChunkStatusTasks.class)
public abstract class ParallelWorldgenMixin {
    @WrapMethod(method = "generateStructureStarts")
    private static CompletableFuture<ChunkAccess> kestrel$structureStarts(WorldGenContext ctx, ChunkStep step,
            StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk, Operation<CompletableFuture<ChunkAccess>> original) {
        return ParallelWorldgen.run(ParallelWorldgen.Step.STRUCTURE_STARTS, () -> original.call(ctx, step, cache, chunk));
    }

    @WrapMethod(method = "generateSurface")
    private static CompletableFuture<ChunkAccess> kestrel$surface(WorldGenContext ctx, ChunkStep step,
            StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk, Operation<CompletableFuture<ChunkAccess>> original) {
        return ParallelWorldgen.run(ParallelWorldgen.Step.SURFACE, () -> original.call(ctx, step, cache, chunk));
    }

    @WrapMethod(method = "generateCarvers")
    private static CompletableFuture<ChunkAccess> kestrel$carvers(WorldGenContext ctx, ChunkStep step,
            StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk, Operation<CompletableFuture<ChunkAccess>> original) {
        return ParallelWorldgen.run(ParallelWorldgen.Step.CARVERS, () -> original.call(ctx, step, cache, chunk));
    }

    @WrapMethod(method = "generateFeatures")
    private static CompletableFuture<ChunkAccess> kestrel$features(WorldGenContext ctx, ChunkStep step,
            StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk, Operation<CompletableFuture<ChunkAccess>> original) {
        return ParallelWorldgen.runLocked(chunk.getPos(), Math.max(1, step.blockStateWriteRadius()),
                () -> original.call(ctx, step, cache, chunk));
    }
}
