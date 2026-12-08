package dev.kestrel.core.metadata;

/**
 * One [[dependencies.modid]] entry from neoforge.mods.toml.
 *
 * @param type required, optional, incompatible or discouraged (FML 2+ semantics)
 */
public record DependencyInfo(String modId, String type, String versionRange, Side side) {
    public boolean isRequired() { return "required".equalsIgnoreCase(type); }
    public boolean isIncompatible() { return "incompatible".equalsIgnoreCase(type); }
}
