package dev.kestrel.neoforge.mixin.client;

import dev.kestrel.neoforge.client.ClientServerHealth;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Feeds {@link ClientServerHealth}: server game time from time packets, and chunk arrivals. */
@Mixin(ClientPacketListener.class)
abstract class ServerHealthMixin {
    @Inject(method = "handleSetTime", at = @At("HEAD"))
    private void kestrel$time(ClientboundSetTimePacket packet, CallbackInfo ci) {
        ClientServerHealth.time(packet.getGameTime());
    }

    @Inject(method = "handleLevelChunkWithLight", at = @At("HEAD"))
    private void kestrel$chunk(ClientboundLevelChunkWithLightPacket packet, CallbackInfo ci) {
        ClientServerHealth.chunk();
    }
}
