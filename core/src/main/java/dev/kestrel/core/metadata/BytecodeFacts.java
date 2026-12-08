package dev.kestrel.core.metadata;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a scan of the mod's classes found.
 *
 * @param referencedTypes internal names of every type referenced by the mod's own classes
 * @param modEntrypoints  class internal name of each {@code @Mod} class mapped to its dist list
 *                        (empty set means "both dists")
 * @param entrypoints     every {@code @Mod} class with its mod id and dists
 * @param eventSubscribers every {@code @EventBusSubscriber} class
 * @param classCount      number of class files in the jar (excluding nested jars)
 */
public record BytecodeFacts(Set<String> referencedTypes, Map<String, Set<String>> modEntrypoints,
                            List<EntryClass> entrypoints, List<EntryClass> eventSubscribers, int classCount) {
    public boolean references(String internalName) { return referencedTypes.contains(internalName); }

    /** True when every @Mod entrypoint is restricted to Dist.CLIENT. */
    public boolean allEntrypointsClientOnly() {
        return !modEntrypoints.isEmpty()
                && modEntrypoints.values().stream().allMatch(d -> d.size() == 1 && d.contains("CLIENT"));
    }
}
