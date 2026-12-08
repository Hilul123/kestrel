package dev.kestrel.core.metadata;

import java.util.Set;

/**
 * A class with a loader annotation: an {@code @Mod} entrypoint or an {@code @EventBusSubscriber}.
 *
 * @param className binary name with dots, e.g. {@code com.example.MyMod}
 * @param modId     the annotation's mod id; null when the annotation doesn't say
 * @param dists     the dists it is restricted to; empty means both
 */
public record EntryClass(String className, String modId, Set<String> dists) {
    public boolean appliesTo(String dist) { return dists.isEmpty() || dists.contains(dist); }
}
