package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.datafixers.DataFixer;
import dev.kestrel.neoforge.server.StructureCaches;
import dev.kestrel.neoforge.server.StructureLayouts;
import dev.kestrel.neoforge.server.WorldgenProfiler;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Structure templates (.nbt): keep loaded ones for the session (like vanilla, even when another mod
 * lets them be dropped), use Kestrel's upgrade cache for old-format files, and time loading for the profiler.
 */
@Mixin(StructureTemplateManager.class)
public abstract class StructureTemplateLoadMixin {
    @Unique
    private final Map<ResourceLocation, StructureTemplate> kestrel$kept = new ConcurrentHashMap<>();

    @WrapMethod(method = "tryLoad")
    private Optional<StructureTemplate> kestrel$load(ResourceLocation id, Operation<Optional<StructureTemplate>> original) {
        if (StructureCaches.keepTemplates) {
            StructureTemplate kept = kestrel$kept.get(id);
            if (kept != null) {
                StructureCaches.keptHits.increment();
                return Optional.of(kept);
            }
        }
        boolean timed = WorldgenProfiler.active();
        long t = timed ? System.nanoTime() : 0;
        Optional<StructureTemplate> loaded = original.call(id);
        if (timed) {
            StructureLayouts.templateNanos.add(System.nanoTime() - t);
            StructureLayouts.templateLoads.increment();
        }
        if (StructureCaches.keepTemplates && loaded.isPresent()) kestrel$kept.put(id, loaded.get());
        return loaded;
    }

    @Inject(method = "remove", at = @At("HEAD"))
    private void kestrel$remove(ResourceLocation id, CallbackInfo ci) {
        kestrel$kept.remove(id);
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void kestrel$reload(ResourceManager resources, CallbackInfo ci) {
        kestrel$kept.clear();
    }

    @WrapOperation(method = "readStructure(Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/util/datafix/DataFixTypes;updateToCurrentVersion(Lcom/mojang/datafixers/DataFixer;Lnet/minecraft/nbt/CompoundTag;I)Lnet/minecraft/nbt/CompoundTag;"))
    private CompoundTag kestrel$upgrade(DataFixTypes type, DataFixer fixer, CompoundTag tag, int version, Operation<CompoundTag> original) {
        return StructureCaches.upgrade(tag, version, original, new Object[]{type, fixer, tag, version});
    }
}
