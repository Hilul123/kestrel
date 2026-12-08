package dev.kestrel.neoforge;

import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforge.resource.ResourcePackLoader;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Serves hot-loaded mods' assets (client resources) and data (recipes, loot, tags, worldgen) as
 * required packs. One pack source per pack type is registered at startup; it lists whatever hot
 * mods are active each time a pack list is built, which for data is every world load.
 */
final class HotPacks {
    private HotPacks() {}

    private record Entry(String name, FileSystem fs) {}

    private static final Map<String, Entry> ACTIVE = new ConcurrentHashMap<>();

    static void onAddPackFinders(AddPackFindersEvent event) {
        PackType type = event.getPackType();
        event.addRepositorySource(consumer -> ACTIVE.forEach((modId, entry) -> {
            try {
                var location = new PackLocationInfo("kestrel/" + modId, Component.literal(entry.name()),
                        PackSource.DEFAULT, Optional.empty());
                Pack pack = ResourcePackLoader.readWithOptionalMeta(location,
                        new PathPackResources.PathResourcesSupplier(entry.fs().getPath("/")),
                        type,
                        new PackSelectionConfig(true, Pack.Position.TOP, false));
                consumer.accept(pack);
            } catch (IOException | RuntimeException e) {
                KestrelMod.LOG.error("Kestrel: can't read assets of hot-loaded mod {}", modId, e);
            }
        }));
    }

    static void add(String modId, String name, Path jar) throws IOException {
        ACTIVE.put(modId, new Entry(name, FileSystems.newFileSystem(jar)));
    }

    static FileSystem fileSystem(String modId) {
        Entry e = ACTIVE.get(modId);
        return e == null ? null : e.fs();
    }

    static void remove(String modId) {
        Entry e = ACTIVE.remove(modId);
        if (e != null) {
            try {
                e.fs().close();
            } catch (IOException ignored) {
                // nothing to do
            }
        }
    }
}
