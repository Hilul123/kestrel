package dev.kestrel.core.classify;

import dev.kestrel.core.metadata.ModEntry;
import dev.kestrel.core.metadata.ModJarInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Decides how late a jar can be loaded, and explains why. It is deliberately conservative:
 * a wrong LIVE verdict can crash a running game, a wrong RESTART verdict only costs a relaunch.
 */
public final class HotLoadClassifier {

    private static final Set<String> BUILTIN_LANGUAGE_LOADERS = Set.of("javafml", "lowcodefml");

    public Classification classify(ModJarInfo jar) {
        List<String> restart = new ArrayList<>();
        List<String> menu = new ArrayList<>();

        // --- Restart: anything that rewrites classes or extends the loader ---
        if (jar.isLibrary()) restart.add("is a " + jar.jarType().toLowerCase() + " jar, which goes on the game's boot layer");
        if (!jar.mixinConfigs().isEmpty())
            restart.add("uses Mixins (" + String.join(", ", jar.mixinConfigs()) + "); they only apply as classes first load");
        if (!jar.accessTransformers().isEmpty()) restart.add("uses access transformers");
        if (jar.hasCoremods()) restart.add("ships coremods");
        if (!jar.loaderServices().isEmpty())
            restart.add("extends the loader itself (" + String.join(", ", jar.loaderServices()) + ")");
        if (jar.modLoader() != null && !BUILTIN_LANGUAGE_LOADERS.contains(jar.modLoader()))
            menu.add("uses the '" + jar.modLoader() + "' language loader, which must already be installed");

        // --- Main menu: registries, networking, game content ---
        Set<String> seen = new TreeSet<>();
        Set<String> clientEvents = new TreeSet<>();
        for (String type : jar.bytecode().referencedTypes()) {
            String hard = Signals.RESTART_TYPES.get(type);
            if (hard != null && !restart.contains(hard)) restart.add(hard);
            String why = Signals.MAIN_MENU_TYPES.get(type);
            if (why != null) seen.add(why);
            if (Signals.isClientRegistrationEvent(type) && !Signals.LIVE_SUPPORTED_CLIENT_EVENTS.contains(type))
                clientEvents.add(type.substring(type.lastIndexOf('/') + 1));
        }
        menu.addAll(seen);
        if (!clientEvents.isEmpty())
            menu.add("uses client setup events that need a full resource reload (" + String.join(", ", clientEvents) + ")");

        boolean clientOnly = isClientOnly(jar);
        if (!jar.isLibrary() && !clientOnly)
            menu.add("is not marked client-only, so it may have server-side behaviour");
        if (jar.hasDataFiles())
            menu.add("ships data pack files (recipes, loot tables, worldgen or tags), which need a data reload");
        if (!jar.nestedJars().isEmpty())
            menu.add("bundles libraries (" + jar.nestedJars().size() + " nested jar(s)) that are checked against loaded ones");

        HotLoadTier tier = !restart.isEmpty() ? HotLoadTier.RESTART
                : !menu.isEmpty() ? HotLoadTier.MAIN_MENU
                : HotLoadTier.LIVE;
        List<String> reasons = new ArrayList<>(restart);
        reasons.addAll(menu);
        return new Classification(jar, tier, clientOnly, List.copyOf(reasons));
    }

    /**
     * Client-only when every @Mod entrypoint is dist=CLIENT, or every mod says the server
     * version doesn't matter (IGNORE_SERVER_VERSION). IGNORE_ALL_VERSION is also used by
     * server-only mods (commands, worldgen), so it only counts when the jar has no data files,
     * touches client classes and shows no server-side work.
     */
    static boolean isClientOnly(ModJarInfo jar) {
        if (jar.mods().isEmpty()) return false;
        if (jar.bytecode().allEntrypointsClientOnly()) return true;
        if (jar.mods().stream().allMatch(m -> "IGNORE_SERVER_VERSION".equals(m.displayTest()))) return true;
        if (!jar.mods().stream().allMatch(ModEntry::declaresServerIndependent)) return false;
        if (jar.hasDataFiles()) return false;
        boolean touchesClient = false;
        for (String t : jar.bytecode().referencedTypes()) {
            if (Signals.isServerSideType(t)) return false;
            if (t.startsWith("net/minecraft/client/")) touchesClient = true;
        }
        return touchesClient;
    }
}
