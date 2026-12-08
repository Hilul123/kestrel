package dev.kestrel.core;

import dev.kestrel.core.classify.Classification;
import dev.kestrel.core.classify.HotLoadClassifier;
import dev.kestrel.core.classify.HotLoadTier;
import dev.kestrel.core.deps.DependencyResolver;
import dev.kestrel.core.deps.LoadPlan;
import dev.kestrel.core.deps.LoadedMod;
import dev.kestrel.core.metadata.ModJarScanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import dev.kestrel.core.deps.VersionRules;

import static org.junit.jupiter.api.Assertions.*;

class DependencyResolverTest {
    @TempDir Path dir;
    final DependencyResolver resolver = new DependencyResolver();
    final Map<String, LoadedMod> loaded = new HashMap<>(Map.of(
            "minecraft", LoadedMod.atStartup("minecraft", "26.3"),
            "neoforge", LoadedMod.atStartup("neoforge", "26.3.0.100")));

    Classification c(TestJars b) throws Exception {
        return new HotLoadClassifier().classify(new ModJarScanner().scan(b.writeTo(dir)));
    }

    @Test
    void ordersDependenciesFirstAndPropagatesTier() throws Exception {
        Classification lib = c(TestJars.mod("corelib").references("net/neoforged/neoforge/registries/DeferredRegister"));
        Classification addon = c(TestJars.mod("addon").clientDist().dependsOn("corelib", "required", "[1,2)", "BOTH"));
        LoadPlan plan = resolver.resolve(List.of(addon, lib), loaded);
        assertTrue(plan.problems().isEmpty(), plan.problems().toString());
        assertEquals(List.of(lib, addon), plan.order());
        assertEquals(HotLoadTier.LIVE, addon.tier());
        assertEquals(HotLoadTier.MAIN_MENU, plan.tierOf(addon), "a live mod on top of a menu-tier lib waits for the menu");
    }

    @Test
    void reportsMissingAndOutOfRangeDependencies() throws Exception {
        Classification missing = c(TestJars.mod("x").dependsOn("nothere", "required", "[1,)", "BOTH"));
        Classification tooOld = c(TestJars.mod("y").dependsOn("neoforge", "required", "[27,)", "BOTH"));
        Classification serverOnlyDep = c(TestJars.mod("z").dependsOn("srv", "required", "*", "SERVER"));
        LoadPlan plan = resolver.resolve(List.of(missing, tooOld, serverOnlyDep), loaded);
        assertTrue(plan.problems().get(missing).contains("missing required mod 'nothere'"));
        assertTrue(plan.problems().get(tooOld).contains("needs 'neoforge' [27,)"));
        assertEquals(List.of(serverOnlyDep), plan.order(), "server-side dependencies don't apply on the client");
    }

    @Test
    void dependentsOfBrokenJarsAreBlocked() throws Exception {
        Classification a = c(TestJars.mod("a").dependsOn("ghost", "required", "*", "BOTH"));
        Classification b = c(TestJars.mod("b").dependsOn("a", "required", "*", "BOTH"));
        LoadPlan plan = resolver.resolve(List.of(a, b), loaded);
        assertTrue(plan.order().isEmpty());
        assertTrue(plan.problems().get(b).contains("depends on 'a'"));
    }

    @Test
    void appliesLoaderLeniency() throws Exception {
        loaded.put("minecraft", LoadedMod.atStartup("minecraft", "1.21.1"));
        // Real case from ATM10: Additional Lights declares minecraft [1.21,1.21.1), FML still loads it on 1.21.1.
        Classification lights = c(TestJars.mod("lights").dependsOn("minecraft", "required", "[1.21,1.21.1)", "BOTH"));
        Classification picky = c(TestJars.mod("picky").dependsOn("neoforge", "required", "[99,)", "BOTH"));
        assertFalse(resolver.resolve(List.of(lights), loaded).problems().isEmpty(), "strict check rejects it");
        VersionRules rules = new VersionRules(Map.of("minecraft", List.of("1.21")), Map.of("picky", Set.of("neoforge")));
        LoadPlan plan = resolver.resolve(List.of(lights, picky), loaded, rules);
        assertTrue(plan.problems().isEmpty(), plan.problems().toString());
    }

    @Test
    void incompatibleModsAreRejected() throws Exception {
        Classification a = c(TestJars.mod("a").dependsOn("neoforge", "incompatible", "*", "BOTH"));
        assertTrue(resolver.resolve(List.of(a), loaded).problems().get(a).contains("incompatible"));
    }

    @Test
    void onlyHotLoadedLiveModsCanBeReplaced() throws Exception {
        loaded.put("zoom", new LoadedMod("zoom", "1.0.0", true, HotLoadTier.LIVE));
        loaded.put("jei", LoadedMod.atStartup("jei", "20.0"));
        Classification zoom2 = c(TestJars.mod("zoom").version("1.1.0").clientDist());
        Classification jei2 = c(TestJars.mod("jei").version("21.0").clientDist());
        LoadPlan plan = resolver.resolve(List.of(zoom2, jei2), loaded);
        assertEquals(List.of("zoom"), plan.replaces());
        assertEquals(List.of(zoom2), plan.order());
        assertTrue(plan.problems().get(jei2).contains("needs a restart"));
    }
}
