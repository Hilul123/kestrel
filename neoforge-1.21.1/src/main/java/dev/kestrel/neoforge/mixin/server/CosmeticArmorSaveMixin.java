package dev.kestrel.neoforge.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.kestrel.neoforge.server.ModFixes;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;

/** Cosmetic Armor Reworked: write player files on a background thread instead of the server thread. */
@Pseudo
@Mixin(targets = "lain.mods.cos.impl.InventoryManager", remap = false)
public abstract class CosmeticArmorSaveMixin {
    @WrapOperation(method = "saveInventory", remap = false,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/nbt/NbtIo;write(Lnet/minecraft/nbt/CompoundTag;Ljava/nio/file/Path;)V"))
    private void kestrel$write(CompoundTag tag, Path file, Operation<Void> original) {
        ModFixes.writeLater(() -> original.call(tag, file));
    }

    /** A player rejoining right after a save must read the finished file. */
    @Inject(method = "loadInventory", remap = false, at = @At("HEAD"))
    private void kestrel$load(CallbackInfo ci) {
        ModFixes.flushWrites();
    }
}
