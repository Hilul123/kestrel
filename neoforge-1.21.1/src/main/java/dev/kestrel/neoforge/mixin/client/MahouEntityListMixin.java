package dev.kestrel.neoforge.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.client.RenderFixes;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.HashSet;

/** Mahou Tsukai: one copy of the entity list per frame for its world renderers, not two per renderer. */
@Pseudo
@Mixin(targets = "stepsword.mahoutsukai.render.RenderUtils", remap = false)
public abstract class MahouEntityListMixin {
    @WrapOperation(method = {"faeRenders", "entityRenders"}, remap = false, at = @At(value = "INVOKE", remap = false,
            target = "Lstepsword/mahoutsukai/proxy/ClientProxy;getAllEntities(Lnet/minecraft/client/multiplayer/ClientLevel;)Ljava/util/HashSet;"))
    private static HashSet<Entity> kestrel$entities(ClientLevel level, Operation<HashSet<Entity>> original) {
        return RenderFixes.mahouEntities(level, () -> original.call(level));
    }
}
