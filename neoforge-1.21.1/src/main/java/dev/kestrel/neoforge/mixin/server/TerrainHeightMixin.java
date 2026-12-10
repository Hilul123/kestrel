package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.server.StructureCaches;
import dev.kestrel.neoforge.server.StructureLayouts;
import dev.kestrel.neoforge.server.WorldgenProfiler;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Structures ask for terrain heights before the terrain exists, which computes a noise column each
 * time. The answer only depends on the generator, world and column, so Kestrel remembers it.
 */
@Mixin(NoiseBasedChunkGenerator.class)
public abstract class TerrainHeightMixin {
    @WrapMethod(method = "getBaseHeight")
    private int kestrel$height(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState random,
            Operation<Integer> original) {
        Integer cached = StructureCaches.cachedHeight(this, random, level.getMinBuildHeight(), level.getHeight(), type.ordinal(), x, z);
        if (cached != null) return cached;
        boolean timed = WorldgenProfiler.active();
        long t = timed ? System.nanoTime() : 0;
        int h = original.call(x, z, type, level, random);
        if (timed) {
            StructureLayouts.heightNanos.add(System.nanoTime() - t);
            StructureLayouts.heightSamples.increment();
        }
        StructureCaches.storeHeight(this, random, level.getMinBuildHeight(), level.getHeight(), type.ordinal(), x, z, h);
        return h;
    }
}
