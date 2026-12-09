package dev.kestrel.neoforge;

import dev.kestrel.core.sched.BudgetedTask;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.language.LanguageInfo;
import net.minecraft.client.resources.language.LanguageManager;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.FallbackResourceManager;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.server.packs.resources.ResourceManager;

import java.nio.file.FileSystem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Adds or removes a small hot mod's assets without a full resource reload: the mod's pack is
 * mounted straight into the live client resource manager under its own namespaces, loose
 * textures are then read on first use, and the language table is rebuilt on a background thread.
 * Only used when {@link dev.kestrel.core.assets.QuickReload} says the jar has nothing that needs
 * atlases, models, sounds or shaders rebuilt. Game thread unless noted.
 */
final class QuickAssets {
    private QuickAssets() {}

    private static MultiPackResourceManager liveManager() {
        if (!(Minecraft.getInstance().getResourceManager() instanceof ReloadableResourceManager rrm)) return null;
        Object current = Reflect.get(ReloadableResourceManager.class, rrm, "resources");
        return current instanceof MultiPackResourceManager mp ? mp : null;
    }

    /** Mounts the mod's namespaces; false (nothing changed) if one is already known or the manager is unusual. */
    static boolean mount(String modId, String name, Set<String> namespaces) {
        MultiPackResourceManager mp = liveManager();
        FileSystem fs = HotPacks.fileSystem(modId);
        if (mp == null || fs == null) return false;
        for (String ns : namespaces) if (mp.getNamespaces().contains(ns)) return false;

        PackResources pack = new PathPackResources(new PackLocationInfo(packId(modId), Component.literal(name),
                PackSource.DEFAULT, Optional.empty()), fs.getPath("/"));
        Map<String, FallbackResourceManager> managers = new HashMap<>(
                Reflect.<Map<String, FallbackResourceManager>>get(MultiPackResourceManager.class, mp, "namespacedManagers"));
        for (String ns : namespaces) {
            FallbackResourceManager fb = new FallbackResourceManager(PackType.CLIENT_RESOURCES, ns);
            fb.push(pack);
            managers.put(ns, fb);
        }
        List<PackResources> packs = new ArrayList<>(Reflect.<List<PackResources>>get(MultiPackResourceManager.class, mp, "packs"));
        packs.add(pack);
        Reflect.set(MultiPackResourceManager.class, mp, "namespacedManagers", managers);
        Reflect.set(MultiPackResourceManager.class, mp, "packs", List.copyOf(packs));
        return true;
    }

    /** Takes the namespaces out again and frees any textures loaded from them. */
    static void unmount(String modId, Set<String> namespaces) {
        MultiPackResourceManager mp = liveManager();
        if (mp != null) {
            Map<String, FallbackResourceManager> managers = new HashMap<>(
                    Reflect.<Map<String, FallbackResourceManager>>get(MultiPackResourceManager.class, mp, "namespacedManagers"));
            managers.keySet().removeAll(namespaces);
            List<PackResources> packs = new ArrayList<>(Reflect.<List<PackResources>>get(MultiPackResourceManager.class, mp, "packs"));
            packs.removeIf(p -> p.packId().equals(packId(modId)));
            Reflect.set(MultiPackResourceManager.class, mp, "namespacedManagers", managers);
            Reflect.set(MultiPackResourceManager.class, mp, "packs", List.copyOf(packs));
        }
        var textures = Minecraft.getInstance().getTextureManager();
        Map<ResourceLocation, ?> byPath = Reflect.get(textures.getClass(), textures, "byPath");
        for (ResourceLocation id : List.copyOf(byPath.keySet()))
            if (namespaces.contains(id.getNamespace())) textures.release(id);
    }

    /** Rebuilds the language table the way LanguageManager does on a reload, reading files off the game thread. */
    static BudgetedTask rebuildLanguage() {
        return new BudgetedTask() {
            CompletableFuture<ClientLanguage> building;

            @Override
            public boolean step() {
                if (building == null) {
                    Minecraft mc = Minecraft.getInstance();
                    LanguageManager languages = mc.getLanguageManager();
                    List<String> codes = new ArrayList<>(List.of(Language.DEFAULT));
                    boolean rtl = false;
                    String selected = languages.getSelected();
                    LanguageInfo info = languages.getLanguage(selected);
                    if (!selected.equals(Language.DEFAULT) && info != null) {
                        codes.add(selected);
                        rtl = info.bidirectional();
                    }
                    ResourceManager rm = mc.getResourceManager();
                    boolean bidi = rtl;
                    building = CompletableFuture.supplyAsync(() -> ClientLanguage.loadFrom(rm, codes, bidi), Util.backgroundExecutor());
                }
                if (!building.isDone()) return false;
                ClientLanguage language = building.join();
                Reflect.call(I18n.class, null, "setLanguage", new Class<?>[]{Language.class}, language);
                Language.inject(language);
                return true;
            }
        };
    }

    private static String packId(String modId) {
        return "kestrel/" + modId;
    }
}
