package dev.kestrel.core.deps;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Loader leniency that a plain version-range check doesn't know about, so Kestrel accepts
 * exactly what the loader accepted at startup.
 *
 * @param alsoAccepted versions that also satisfy a range for a mod id. FML's VersionSupportMatrix
 *                     lets mods built for 1.21 (and NeoForge 21.0.166) load on 1.21.1.
 * @param softened     FML dependency overrides ({@code dependencyOverrides.mod = ["-dep"]} in
 *                     fml.toml): mod id to the dependencies whose version/incompatibility
 *                     constraints are ignored.
 */
public record VersionRules(Map<String, List<String>> alsoAccepted, Map<String, Set<String>> softened) {
    public static final VersionRules NONE = new VersionRules(Map.of(), Map.of());

    boolean isSoftened(String modId, String dependency) {
        return softened.getOrDefault(modId, Set.of()).contains(dependency);
    }
}
