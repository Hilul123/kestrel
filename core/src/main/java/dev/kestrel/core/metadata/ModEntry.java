package dev.kestrel.core.metadata;

import java.util.List;

/** One [[mods]] entry from neoforge.mods.toml. */
public record ModEntry(
        String modId,
        String version,
        String displayName,
        /** displayTest value, e.g. MATCH_VERSION, IGNORE_SERVER_VERSION, IGNORE_ALL_VERSION, NONE. */
        String displayTest,
        List<DependencyInfo> dependencies) {

    /** A mod that says "the server does not need me" is a strong client-only signal. */
    public boolean declaresServerIndependent() {
        return "IGNORE_ALL_VERSION".equals(displayTest) || "IGNORE_SERVER_VERSION".equals(displayTest);
    }
}
