package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.server.StructureLayouts;
import dev.kestrel.neoforge.server.WorldgenProfiler;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;

/** Profiler only: structures ask for terrain heights before the terrain exists, which computes noise columns. */
@Mixin(NoiseBasedChunkGenerator.class)
public abstract class TerrainHeightMixin {
    @WrapMethod(method = "getBaseHeight")
    private int kestrel$height(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState random,
            Operation<Integer> original) {
        if (!WorldgenProfiler.active()) return original.call(x, z, type, level, random);
        long t = System.nanoTime();
        try {
            return original.call(x, z, type, level, random);
        } finally {
            StructureLayouts.heightNanos.add(System.nanoTime() - t);
            StructureLayouts.heightSamples.increment();
        }
    }
}
