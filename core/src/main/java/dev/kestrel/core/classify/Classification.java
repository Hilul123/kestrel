package dev.kestrel.core.classify;

import dev.kestrel.core.metadata.ModJarInfo;

import java.util.List;

/**
 * The verdict for one jar.
 *
 * @param reasons why the tier is what it is, most severe first; empty for a clean LIVE mod
 */
public record Classification(ModJarInfo jar, HotLoadTier tier, boolean clientOnly, List<String> reasons) {
    /** Only LIVE mods are tracked closely enough to be unloaded again. */
    public boolean unloadable() { return tier == HotLoadTier.LIVE; }
}
