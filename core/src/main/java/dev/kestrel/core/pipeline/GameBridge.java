package dev.kestrel.core.pipeline;

import dev.kestrel.core.classify.HotLoadTier;
import dev.kestrel.core.deps.LoadedMod;
import dev.kestrel.core.deps.VersionRules;
import dev.kestrel.core.sched.BudgetedTask;

import java.util.List;
import java.util.Map;

/**
 * Everything the loader-independent pipeline needs from the running game. The NeoForge
 * integration module implements this; tests use a fake. All methods are called from
 * Kestrel's control thread except the returned tasks, which run on the game thread.
 */
public interface GameBridge {
    GameState state();

    /** Every mod currently running, including minecraft, neoforge and fml themselves. */
    Map<String, LoadedMod> loadedMods();

    /** The loader that sees Minecraft, NeoForge and all startup mods. */
    ClassLoader gameClassLoader();

    /**
     * Main-thread steps that switch a mod on: create its mod container, construct its @Mod
     * classes, fire the setup events for this mod only, then reload its resources.
     */
    List<BudgetedTask> activationSteps(HotMod mod);

    /** Main-thread steps that switch a LIVE mod off: remove its listeners, key mappings, GUI layers and resources. */
    List<BudgetedTask> deactivationSteps(HotMod mod);

    void notify(Notice notice);

    /** The loader's extra version leniency (FML's support matrix and dependency overrides). */
    default VersionRules versionRules() { return VersionRules.NONE; }

    /**
     * The strictest tier this bridge knows how to load. Jars above it are treated as
     * "load on next launch" until the bridge grows support (milestone 2 bridges support LIVE only).
     */
    default HotLoadTier maxSupportedTier() { return HotLoadTier.MAIN_MENU; }

    /** Convenience for bridges: tier a state can take. */
    default boolean canLoadNow(HotLoadTier tier) { return state().allows(tier); }
}
