package dev.kestrel.core.assets;

import dev.kestrel.core.metadata.ModJarInfo;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Decides whether a hot mod's client assets can be added without a full resource reload.
 * <p>
 * A full reload rebuilds every texture atlas, model, sound and shader of every mod, which takes
 * many seconds in a large pack. Language files and loose textures (GUI images, entity textures)
 * are read on demand, so for a mod that only ships those, in its own namespace, it is enough to
 * add the mod's pack to the live resource manager and rebuild the language table.
 */
public final class QuickReload {
    private QuickReload() {}

    /** Texture folders that vanilla stitches into atlases; anything here needs a full reload. */
    private static final List<String> ATLAS_TEXTURES = List.of(
            "textures/block", "textures/item", "textures/particle", "textures/painting",
            "textures/mob_effect", "textures/trims", "textures/map", "textures/gui/sprites",
            "textures/entity/chest", "textures/entity/shulker", "textures/entity/bed",
            "textures/entity/signs", "textures/entity/banner", "textures/entity/shield",
            "textures/entity/decorated_pot", "textures/entity/conduit", "textures/entity/bell");

    /** Why the jar needs a full reload, or empty if the quick path is safe as far as the jar shows. */
    public static Optional<String> whyFullReload(ModJarInfo jar) {
        if (jar.hasDataFiles()) return Optional.of("it ships data files");
        for (String dir : jar.assetDirs()) {
            int slash = dir.indexOf('/');
            String ns = slash < 0 ? dir : dir.substring(0, slash);
            String folder = slash < 0 ? "" : dir.substring(slash + 1);
            if (ns.isEmpty() || ns.equals("minecraft")) return Optional.of("it changes Minecraft's own assets");
            if (folder.equals("lang")) continue;
            if (folder.equals("textures") || folder.startsWith("textures/")) {
                for (String atlas : ATLAS_TEXTURES)
                    if (folder.equals(atlas) || folder.startsWith(atlas + "/"))
                        return Optional.of("its textures go into a texture atlas (" + folder + ")");
                continue;
            }
            return Optional.of("it ships " + (folder.isEmpty() ? "files like sounds.json" : folder));
        }
        return Optional.empty();
    }

    /** Asset namespaces the jar adds; the game must not already know any of them for the quick path. */
    public static Set<String> namespaces(ModJarInfo jar) {
        Set<String> out = new TreeSet<>();
        for (String dir : jar.assetDirs()) {
            int slash = dir.indexOf('/');
            out.add(slash < 0 ? dir : dir.substring(0, slash));
        }
        return out;
    }
}
