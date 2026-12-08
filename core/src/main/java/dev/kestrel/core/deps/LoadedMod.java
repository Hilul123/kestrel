package dev.kestrel.core.deps;

import dev.kestrel.core.classify.HotLoadTier;

/**
 * A mod that is already running.
 *
 * @param hotLoaded true when Kestrel loaded it after startup (only those can be replaced in place)
 * @param tier      the tier it was loaded under; null for mods loaded at startup
 */
public record LoadedMod(String modId, String version, boolean hotLoaded, HotLoadTier tier) {
    public static LoadedMod atStartup(String modId, String version) {
        return new LoadedMod(modId, version, false, null);
    }
}
