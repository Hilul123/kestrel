package dev.kestrel.core.deps;

import dev.kestrel.core.classify.Classification;
import dev.kestrel.core.classify.HotLoadTier;

import java.util.List;
import java.util.Map;

/**
 * The result of resolving a batch of new jars.
 *
 * @param order          jars that can be loaded, dependencies first
 * @param effectiveTiers tier per jar after taking its dependencies into account
 * @param replaces       modIds of hot-loaded mods that must be unloaded first (upgrades)
 * @param problems       jars that cannot be loaded at all right now, with the reason
 */
public record LoadPlan(List<Classification> order,
                       Map<Classification, HotLoadTier> effectiveTiers,
                       List<String> replaces,
                       Map<Classification, String> problems) {
    public HotLoadTier tierOf(Classification c) { return effectiveTiers.getOrDefault(c, c.tier()); }
}
