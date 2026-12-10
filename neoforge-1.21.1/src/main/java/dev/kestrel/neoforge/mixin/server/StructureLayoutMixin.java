package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.kestrel.core.server.BoxHoles;
import dev.kestrel.neoforge.server.StructureLayouts;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.IdentityHashMap;

/**
 * In {@code JigsawPlacement.Placer.tryPlacingChildren} vanilla checks every candidate piece
 * against a free-space shape ({@code joinIsNotEmpty(free, piece, ONLY_SECOND)}) and then cuts
 * the placed piece out of it ({@code joinUnoptimized(free, piece, ONLY_FIRST)}), a shape that
 * grows more complex with every piece. Kestrel leaves the shape as it started (a box, or the
 * structure's range minus its start piece) and remembers the cut-out pieces as boxes, so a
 * check is "inside the starting shape and touching no placed box". Same answers, much faster.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement$Placer")
public abstract class StructureLayoutMixin {
    @Unique private final IdentityHashMap<VoxelShape, BoxHoles> kestrel$holes = new IdentityHashMap<>();
    @Unique private final boolean kestrel$fast = StructureLayouts.enabled;
    @Unique private final int kestrel$maxChecks = StructureLayouts.maxChecks;
    @Unique private int kestrel$checks;
    @Unique private boolean kestrel$capped;
    @Unique private boolean kestrel$counted;

    @WrapOperation(method = "tryPlacingChildren", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/shapes/Shapes;joinIsNotEmpty(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Z"))
    private boolean kestrel$fits(VoxelShape free, VoxelShape piece, BooleanOp op, Operation<Boolean> original,
            @Local(argsOnly = true) PoolElementStructurePiece parent) {
        if (!kestrel$counted) {
            kestrel$counted = true;
            StructureLayouts.layouts.increment();
        }
        StructureLayouts.checks.increment();
        if (kestrel$maxChecks > 0 && ++kestrel$checks > kestrel$maxChecks) {
            if (!kestrel$capped) {
                kestrel$capped = true;
                StructureLayouts.cappedLayout(parent);
            }
            return true; // "doesn't fit": the layout stops growing
        }
        if (kestrel$fast && op == BooleanOp.ONLY_SECOND && !piece.isEmpty()) {
            BoxHoles holes = kestrel$holes.get(free);
            if (holes != null) {
                StructureLayouts.counted();
                AABB b = piece.bounds();
                if (holes.overlapsAny(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ)) return true;
            }
        }
        return original.call(free, piece, op);
    }

    @WrapOperation(method = "tryPlacingChildren", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/shapes/Shapes;joinUnoptimized(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape kestrel$cutOut(VoxelShape free, VoxelShape piece, BooleanOp op, Operation<VoxelShape> original) {
        if (!kestrel$fast || op != BooleanOp.ONLY_FIRST || free == Shapes.block() || free.isEmpty() || piece.isEmpty()) {
            StructureLayouts.slowCutOuts.increment();
            return original.call(free, piece, op);
        }
        StructureLayouts.fastCutOuts.increment();
        AABB b = piece.bounds();
        kestrel$holes.computeIfAbsent(free, f -> new BoxHoles()).add(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
        return free;
    }
}
