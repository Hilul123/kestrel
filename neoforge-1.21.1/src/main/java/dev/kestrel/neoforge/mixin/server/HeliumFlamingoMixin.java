package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kestrel.neoforge.server.ModFixes;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

import java.util.List;

/** Reliquified Artifacts: look up the Helium Flamingo's Curios slots once per tick, not on every swim check. */
@Pseudo
@Mixin(targets = "it.hurts.shatterbyte.reliquified_artifacts.items.charm.HeliumFlamingoItem", remap = false)
public abstract class HeliumFlamingoMixin {
    @WrapMethod(method = "getSlots", remap = false)
    private static List<?> kestrel$slots(Player player, Operation<List<?>> original) {
        return ModFixes.flamingoSlots(player, original);
    }
}
