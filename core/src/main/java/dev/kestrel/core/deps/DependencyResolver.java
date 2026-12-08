package dev.kestrel.core.deps;

import dev.kestrel.core.classify.Classification;
import dev.kestrel.core.classify.HotLoadTier;
import dev.kestrel.core.metadata.DependencyInfo;
import dev.kestrel.core.metadata.ModEntry;
import dev.kestrel.core.metadata.Side;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks a batch of new jars against the running mod set (plus each other) and orders them
 * so dependencies load first. Runs on the client, so SERVER-side dependencies are ignored,
 * matching FML.
 */
public final class DependencyResolver {

    public LoadPlan resolve(List<Classification> batch, Map<String, LoadedMod> loaded) {
        return resolve(batch, loaded, VersionRules.NONE);
    }

    public LoadPlan resolve(List<Classification> batch, Map<String, LoadedMod> loaded, VersionRules rules) {
        Map<String, Classification> byModId = new HashMap<>();
        Map<String, String> batchVersions = new HashMap<>();
        Map<Classification, String> problems = new LinkedHashMap<>();
        List<String> replaces = new ArrayList<>();

        for (Classification c : batch) {
            for (ModEntry m : c.jar().mods()) {
                if (byModId.containsKey(m.modId())) {
                    problems.put(c, "mod id '" + m.modId() + "' is in more than one new jar");
                    continue;
                }
                byModId.put(m.modId(), c);
                batchVersions.put(m.modId(), m.version());
                LoadedMod existing = loaded.get(m.modId());
                if (existing != null) {
                    if (existing.hotLoaded() && existing.tier() == HotLoadTier.LIVE) replaces.add(m.modId());
                    else problems.put(c, "'" + m.modId() + "' is already loaded; replacing it needs a restart");
                }
            }
        }

        // Effective tier = strictest of own tier and every in-batch dependency's tier.
        Map<Classification, HotLoadTier> tiers = new LinkedHashMap<>();
        for (Classification c : batch) {
            if (problems.containsKey(c)) continue;
            String err = checkDependencies(c, loaded, batchVersions, rules);
            if (err != null) problems.put(c, err);
        }
        // Problems propagate to dependents.
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Classification c : batch) {
                if (problems.containsKey(c)) continue;
                for (DependencyInfo d : requiredClientDeps(c)) {
                    Classification dep = byModId.get(d.modId());
                    if (dep != null && dep != c && problems.containsKey(dep) && !loaded.containsKey(d.modId())) {
                        problems.put(c, "depends on '" + d.modId() + "', which cannot load: " + problems.get(dep));
                        changed = true;
                        break;
                    }
                }
            }
        }

        List<Classification> order = new ArrayList<>();
        Set<Classification> visiting = new HashSet<>();
        Set<Classification> done = new HashSet<>();
        for (Classification c : batch) {
            if (!problems.containsKey(c)) visit(c, byModId, problems, visiting, done, order, tiers);
        }
        order.removeIf(problems::containsKey);
        tiers.keySet().removeIf(problems::containsKey);
        return new LoadPlan(List.copyOf(order), Map.copyOf(tiers), List.copyOf(replaces), Map.copyOf(problems));
    }

    private HotLoadTier visit(Classification c, Map<String, Classification> byModId, Map<Classification, String> problems,
                              Set<Classification> visiting, Set<Classification> done,
                              List<Classification> order, Map<Classification, HotLoadTier> tiers) {
        if (done.contains(c)) return tiers.getOrDefault(c, c.tier());
        if (!visiting.add(c)) {
            problems.put(c, "circular dependency");
            return HotLoadTier.RESTART;
        }
        HotLoadTier tier = c.tier();
        for (DependencyInfo d : requiredClientDeps(c)) {
            Classification dep = byModId.get(d.modId());
            if (dep != null && dep != c) tier = tier.atLeast(visit(dep, byModId, problems, visiting, done, order, tiers));
        }
        visiting.remove(c);
        done.add(c);
        tiers.put(c, tier);
        order.add(c);
        return tier;
    }

    private static List<DependencyInfo> requiredClientDeps(Classification c) {
        List<DependencyInfo> out = new ArrayList<>();
        for (ModEntry m : c.jar().mods())
            for (DependencyInfo d : m.dependencies())
                if (d.isRequired() && d.side() != Side.SERVER) out.add(d);
        return out;
    }

    private static String checkDependencies(Classification c, Map<String, LoadedMod> loaded, Map<String, String> batch,
                                            VersionRules rules) {
        for (ModEntry m : c.jar().mods()) {
            for (DependencyInfo d : m.dependencies()) {
                if (d.side() == Side.SERVER) continue;
                boolean softened = rules.isSoftened(m.modId(), d.modId());
                String have = batch.containsKey(d.modId()) ? batch.get(d.modId())
                        : loaded.containsKey(d.modId()) ? loaded.get(d.modId()).version() : null;
                if (d.isIncompatible()) {
                    if (!softened && have != null && inRange(have, d.versionRange()))
                        return "incompatible with '" + d.modId() + "' " + have;
                } else if (d.isRequired()) {
                    if (have == null) return "missing required mod '" + d.modId() + "' " + d.versionRange();
                    if (!softened && !inRange(have, d.versionRange())
                            && rules.alsoAccepted().getOrDefault(d.modId(), List.of()).stream().noneMatch(v -> inRange(v, d.versionRange())))
                        return "needs '" + d.modId() + "' " + d.versionRange() + " but " + have + " is present";
                }
            }
        }
        return null;
    }

    static boolean inRange(String version, String range) {
        if (range == null || range.isBlank() || range.equals("*")) return true;
        if ("0.0NONE".equals(version)) return true; // FML accepts mods with no version set
        try {
            return VersionRange.createFromVersionSpec(range).containsVersion(new DefaultArtifactVersion(version));
        } catch (InvalidVersionSpecificationException e) {
            return false;
        }
    }
}
