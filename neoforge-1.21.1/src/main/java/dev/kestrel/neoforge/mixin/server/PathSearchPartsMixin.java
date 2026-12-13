package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.server.EntityParts;
import dev.kestrel.neoforge.server.EntityParts.Part;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.pathfinder.Path;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Set;

/** Times path searches (A*) while a profile runs; they happen inside goals and navigation. */
@Mixin(PathNavigation.class)
abstract class PathSearchPartsMixin {
    @WrapMethod(method = "createPath(Ljava/util/Set;IZIF)Lnet/minecraft/world/level/pathfinder/Path;", require = 0)
    private Path kestrel$search(Set<BlockPos> targets, int regionOffset, boolean offsetUpward, int accuracy, float followRange,
                                Operation<Path> op) {
        if (!EntityParts.on()) return op.call(targets, regionOffset, offsetUpward, accuracy, followRange);
        long t = System.nanoTime();
        try {
            return op.call(targets, regionOffset, offsetUpward, accuracy, followRange);
        } finally {
            EntityParts.add(Part.PATH_SEARCH, System.nanoTime() - t);
        }
    }
}
