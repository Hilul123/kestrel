package dev.kestrel.neoforge.mixin.server;

import dev.kestrel.core.profile.WorldgenReport.Kind;
import dev.kestrel.neoforge.server.WorldgenProfiler;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

/**
 * Times each chunk generation step while profiling. Only the part that runs inside the step
 * method is counted; steps that hand work to another thread (noise) are undercounted.
 */
@Mixin(ChunkStatusTasks.class)
public abstract class WorldgenStepMixin {
    @Inject(method = "generateStructureStarts", at = @At("HEAD"), require = 0)
    private static void kestrel$generateStructureStartsStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "generateStructureStarts", at = @At("RETURN"), require = 0)
    private static void kestrel$generateStructureStartsEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "structure starts");
    }

    @Inject(method = "generateStructureReferences", at = @At("HEAD"), require = 0)
    private static void kestrel$generateStructureReferencesStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "generateStructureReferences", at = @At("RETURN"), require = 0)
    private static void kestrel$generateStructureReferencesEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "structure references");
    }

    @Inject(method = "generateBiomes", at = @At("HEAD"), require = 0)
    private static void kestrel$generateBiomesStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "generateBiomes", at = @At("RETURN"), require = 0)
    private static void kestrel$generateBiomesEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "biomes");
    }

    @Inject(method = "generateNoise", at = @At("HEAD"), require = 0)
    private static void kestrel$generateNoiseStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "generateNoise", at = @At("RETURN"), require = 0)
    private static void kestrel$generateNoiseEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "noise (terrain shape)");
    }

    @Inject(method = "generateSurface", at = @At("HEAD"), require = 0)
    private static void kestrel$generateSurfaceStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "generateSurface", at = @At("RETURN"), require = 0)
    private static void kestrel$generateSurfaceEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "surface");
    }

    @Inject(method = "generateCarvers", at = @At("HEAD"), require = 0)
    private static void kestrel$generateCarversStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "generateCarvers", at = @At("RETURN"), require = 0)
    private static void kestrel$generateCarversEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "carvers (caves)");
    }

    @Inject(method = "generateFeatures", at = @At("HEAD"), require = 0)
    private static void kestrel$generateFeaturesStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "generateFeatures", at = @At("RETURN"), require = 0)
    private static void kestrel$generateFeaturesEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "features + structures");
    }

    @Inject(method = "initializeLight", at = @At("HEAD"), require = 0)
    private static void kestrel$initializeLightStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "initializeLight", at = @At("RETURN"), require = 0)
    private static void kestrel$initializeLightEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "light init");
    }

    @Inject(method = "light", at = @At("HEAD"), require = 0)
    private static void kestrel$lightStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "light", at = @At("RETURN"), require = 0)
    private static void kestrel$lightEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "light");
    }

    @Inject(method = "generateSpawn", at = @At("HEAD"), require = 0)
    private static void kestrel$generateSpawnStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "generateSpawn", at = @At("RETURN"), require = 0)
    private static void kestrel$generateSpawnEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "initial mobs");
    }

    @Inject(method = "full", at = @At("HEAD"), require = 0)
    private static void kestrel$fullStart(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.begin();
    }

    @Inject(method = "full", at = @At("RETURN"), require = 0)
    private static void kestrel$fullEnd(CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (WorldgenProfiler.active()) WorldgenProfiler.end(Kind.STEP, "finish chunk (main thread)");
    }
}
