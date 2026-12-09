package dev.kestrel.core.metadata;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** Everything Kestrel learned about one jar in the mods folder. */
public record ModJarInfo(
        Path path,
        /** MOD, LIBRARY, GAMELIBRARY (from the FMLModType manifest attribute), or MOD when mods.toml is present. */
        String jarType,
        /** modLoader from mods.toml, e.g. javafml, lowcodefml, kotlinforforge. Null for libraries. */
        String modLoader,
        List<ModEntry> mods,
        List<String> mixinConfigs,
        List<String> accessTransformers,
        boolean hasCoremods,
        /** Service interfaces this jar implements under META-INF/services that belong to FML/NeoForge SPI. */
        List<String> loaderServices,
        /** Paths of nested jars declared in META-INF/jarjar/metadata.json. */
        List<String> nestedJars,
        /** True when the jar ships data pack files (data/...): recipes, loot tables, worldgen, tags. */
        boolean hasDataFiles,
        /** True when the jar ships client assets (assets/...): textures, models, lang, sounds. */
        boolean hasAssets,
        /** Folders under assets/ as "namespace/folder" (up to three levels), e.g. "zoom/lang", "zoom/textures/gui". */
        Set<String> assetDirs,
        BytecodeFacts bytecode) {

    public boolean isLibrary() { return !"MOD".equals(jarType); }

    public String displayName() {
        if (mods.isEmpty()) return path.getFileName().toString();
        return mods.get(0).displayName() != null ? mods.get(0).displayName() : mods.get(0).modId();
    }
}
