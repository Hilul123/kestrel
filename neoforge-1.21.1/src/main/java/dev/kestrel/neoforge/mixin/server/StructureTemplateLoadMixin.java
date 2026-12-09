package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.server.StructureLayouts;
import dev.kestrel.neoforge.server.WorldgenProfiler;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Optional;

/** Profiler only: how long loading structure templates (.nbt) from disk takes during generation. */
@Mixin(StructureTemplateManager.class)
public abstract class StructureTemplateLoadMixin {
    @WrapMethod(method = "tryLoad")
    private Optional<StructureTemplate> kestrel$load(ResourceLocation id, Operation<Optional<StructureTemplate>> original) {
        if (!WorldgenProfiler.active()) return original.call(id);
        long t = System.nanoTime();
        try {
            return original.call(id);
        } finally {
            StructureLayouts.templateNanos.add(System.nanoTime() - t);
            StructureLayouts.templateLoads.increment();
        }
    }
}
