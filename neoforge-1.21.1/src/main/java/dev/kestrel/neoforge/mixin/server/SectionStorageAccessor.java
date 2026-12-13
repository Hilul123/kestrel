package dev.kestrel.neoforge.mixin.server;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Optional;

/** Read access to the in-memory section map of POI storage (to look up a section without a disk read). */
@Mixin(SectionStorage.class)
public interface SectionStorageAccessor {
    @Accessor("storage")
    Long2ObjectMap<Optional<?>> kestrel$storage();
}
