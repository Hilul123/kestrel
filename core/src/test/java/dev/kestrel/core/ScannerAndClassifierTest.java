package dev.kestrel.core;

import dev.kestrel.core.assets.QuickReload;
import dev.kestrel.core.classify.Classification;
import dev.kestrel.core.classify.HotLoadClassifier;
import dev.kestrel.core.classify.HotLoadTier;
import dev.kestrel.core.metadata.ModJarInfo;
import dev.kestrel.core.metadata.ModJarScanner;
import dev.kestrel.core.metadata.Side;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ScannerAndClassifierTest {
    static final String NF = "net/neoforged/neoforge/";
    @TempDir Path dir;
    final ModJarScanner scanner = new ModJarScanner();
    final HotLoadClassifier classifier = new HotLoadClassifier();

    Classification classify(TestJars b) throws Exception { return classifier.classify(scanner.scan(b.writeTo(dir))); }

    @Test
    void readsModsTomlManifestAndBytecode() throws Exception {
        Path jar = TestJars.mod("minihud").version("2.3.1").clientDist().displayTest("IGNORE_ALL_VERSION")
                .mixin("minihud.mixins.json").manifestMixin("extra.mixins.json").accessTransformer()
                .dependsOn("neoforge", "required", "[26.3,)", "BOTH")
                .dependsOn("jei", "optional", "*", "CLIENT")
                .references(NF + "client/event/RegisterKeyMappingsEvent")
                .file("META-INF/jarjar/metadata.json", "{\"jars\":[{\"path\":\"META-INF/jarjar/lib.jar\"}]}")
                .writeTo(dir);
        ModJarInfo info = scanner.scan(jar);

        assertEquals("MOD", info.jarType());
        assertEquals("javafml", info.modLoader());
        assertEquals("minihud", info.mods().get(0).modId());
        assertEquals("2.3.1", info.mods().get(0).version(), "${file.jarVersion} comes from the manifest");
        assertEquals("IGNORE_ALL_VERSION", info.mods().get(0).displayTest());
        assertEquals(List.of("extra.mixins.json", "minihud.mixins.json"), info.mixinConfigs());
        assertEquals(List.of("META-INF/accesstransformer.cfg"), info.accessTransformers());
        assertEquals(List.of("META-INF/jarjar/lib.jar"), info.nestedJars());
        assertEquals(2, info.mods().get(0).dependencies().size());
        assertEquals(Side.CLIENT, info.mods().get(0).dependencies().get(1).side());
        assertTrue(info.bytecode().references(NF + "client/event/RegisterKeyMappingsEvent"));
        assertEquals(Set.of("CLIENT"), info.bytecode().modEntrypoints().get(TestJars.mainClass("minihud")));
        assertTrue(info.bytecode().allEntrypointsClientOnly());
        assertEquals("minihud", info.bytecode().entrypoints().get(0).modId());
        assertEquals("test.minihud.Main", info.bytecode().entrypoints().get(0).className());
        assertFalse(info.hasAssets());
    }

    @Test
    void findsEventSubscribersAndAssets() throws Exception {
        ModJarInfo info = scanner.scan(TestJars.mod("subs").clientDist().eventSubscriber("CLIENT")
                .file("assets/subs/lang/en_us.json", "{}").writeTo(dir));
        var sub = info.bytecode().eventSubscribers().get(0);
        assertEquals("subs", sub.modId());
        assertTrue(sub.appliesTo("CLIENT"));
        assertFalse(sub.appliesTo("DEDICATED_SERVER"));
        assertTrue(info.hasAssets());
        ModJarInfo both = scanner.scan(TestJars.mod("both").eventSubscriber(null).writeTo(dir));
        assertTrue(both.bytecode().eventSubscribers().get(0).appliesTo("DEDICATED_SERVER"));
    }

    @Test
    void cleanClientModIsLive() throws Exception {
        Classification c = classify(TestJars.mod("zoom").clientDist()
                .references(NF + "client/event/RegisterKeyMappingsEvent")
                .references(NF + "client/event/RenderGuiEvent"));
        assertEquals(HotLoadTier.LIVE, c.tier(), c.reasons().toString());
        assertTrue(c.clientOnly());
        assertTrue(c.unloadable());
    }

    @Test
    void ignoreAllVersionCountsAsClientOnlyWhenItTouchesClientCode() throws Exception {
        Classification c = classify(TestJars.mod("hud").displayTest("IGNORE_ALL_VERSION")
                .references("net/minecraft/client/Minecraft"));
        assertEquals(HotLoadTier.LIVE, c.tier(), c.reasons().toString());
    }

    @Test
    void serverOnlyModsUsingIgnoreAllVersionAreNotClientOnly() throws Exception {
        // Worldgen data mod (real-world case: structure packs shipped as mods).
        Classification worldgen = classify(TestJars.mod("towns").displayTest("IGNORE_ALL_VERSION")
                .file("data/towns/worldgen/structure/house.json", "{}"));
        assertFalse(worldgen.clientOnly());
        assertEquals(HotLoadTier.MAIN_MENU, worldgen.tier());
        assertTrue(worldgen.reasons().stream().anyMatch(r -> r.contains("data pack files")), worldgen.reasons().toString());

        // Server commands mod (real-world case: permission/rank mods).
        Classification commands = classify(TestJars.mod("ranks").displayTest("IGNORE_ALL_VERSION")
                .references("net/minecraft/client/Minecraft")
                .references(NF + "event/RegisterCommandsEvent"));
        assertFalse(commands.clientOnly());

        // No client code at all.
        assertFalse(classify(TestJars.mod("nothing").displayTest("IGNORE_ALL_VERSION")).clientOnly());
        assertTrue(classify(TestJars.mod("srvver").displayTest("IGNORE_SERVER_VERSION")).clientOnly());
    }

    @Test
    void emptyAccessTransformerFilesAreIgnored() throws Exception {
        Classification c = classify(TestJars.mod("tmpl").clientDist()
                .file("META-INF/accesstransformer.cfg", "# Access transformers go here\n\n"));
        assertTrue(c.jar().accessTransformers().isEmpty());
        assertEquals(HotLoadTier.LIVE, c.tier(), c.reasons().toString());
    }

    @Test
    void clientCommandsAreFineLive() throws Exception {
        Classification c = classify(TestJars.mod("calc").clientDist()
                .references(NF + "client/event/RegisterClientCommandsEvent"));
        assertEquals(HotLoadTier.LIVE, c.tier(), c.reasons().toString());
    }

    @Test
    void registryContentNeedsTitleScreen() throws Exception {
        Classification c = classify(TestJars.mod("blocks").references(NF + "registries/DeferredRegister$Blocks"));
        assertEquals(HotLoadTier.MAIN_MENU, c.tier());
        assertTrue(c.reasons().contains("adds blocks"), c.reasons().toString());
    }

    @Test
    void newRegistriesNeedRestart() throws Exception {
        Classification c = classify(TestJars.mod("newreg").references(NF + "registries/NewRegistryEvent"));
        assertEquals(HotLoadTier.RESTART, c.tier());
        assertTrue(c.reasons().contains("creates new registries"), c.reasons().toString());
    }

    @Test
    void clientModWithRenderersNeedsTitleScreen() throws Exception {
        Classification c = classify(TestJars.mod("skins").clientDist()
                .references(NF + "client/event/EntityRenderersEvent$RegisterRenderers"));
        assertEquals(HotLoadTier.MAIN_MENU, c.tier());
    }

    @Test
    void networkPayloadsNeedTitleScreen() throws Exception {
        Classification c = classify(TestJars.mod("net").clientDist()
                .references(NF + "network/event/RegisterPayloadHandlersEvent"));
        assertEquals(HotLoadTier.MAIN_MENU, c.tier());
    }

    @Test
    void commonModWithoutSignalsStillNeedsTitleScreen() throws Exception {
        assertEquals(HotLoadTier.MAIN_MENU, classify(TestJars.mod("common")).tier());
    }

    @Test
    void mixinsAccessTransformersAndLibrariesNeedRestart() throws Exception {
        assertEquals(HotLoadTier.RESTART, classify(TestJars.mod("a").clientDist().mixin("a.mixins.json")).tier());
        assertEquals(HotLoadTier.RESTART, classify(TestJars.mod("b").clientDist().manifestMixin("b.mixins.json")).tier());
        assertEquals(HotLoadTier.RESTART, classify(TestJars.mod("c").clientDist().accessTransformer()).tier());
        assertEquals(HotLoadTier.RESTART, classify(TestJars.mod("d").library("GAMELIBRARY")).tier());
        assertEquals(HotLoadTier.RESTART, classify(TestJars.mod("e").clientDist()
                .file("META-INF/services/net.neoforged.neoforgespi.locating.IModFileCandidateLocator", "x.Y")).tier());
        assertEquals(HotLoadTier.RESTART, classify(TestJars.mod("f").clientDist().file("META-INF/coremods.json", "{}")).tier());
    }

    @Test
    void quickReloadOnlyForLangAndLooseTextures() throws Exception {
        ModJarInfo hud = scanner.scan(TestJars.mod("hud").clientDist()
                .file("assets/hud/lang/en_us.json", "{}")
                .file("assets/hud/textures/gui/panel.png", "x")
                .file("assets/hud/textures/entity/ghost.png", "x").writeTo(dir));
        assertEquals(Set.of("hud/lang", "hud/textures/gui", "hud/textures/entity"), hud.assetDirs());
        assertTrue(QuickReload.whyFullReload(hud).isEmpty());
        assertEquals(Set.of("hud"), QuickReload.namespaces(hud));

        ModJarInfo sprites = scanner.scan(TestJars.mod("spr").clientDist()
                .file("assets/spr/textures/gui/sprites/icon.png", "x").writeTo(dir));
        assertTrue(QuickReload.whyFullReload(sprites).orElseThrow().contains("atlas"));

        ModJarInfo sounds = scanner.scan(TestJars.mod("snd").clientDist()
                .file("assets/snd/sounds.json", "{}").writeTo(dir));
        assertTrue(QuickReload.whyFullReload(sounds).isPresent());

        ModJarInfo models = scanner.scan(TestJars.mod("mdl").clientDist()
                .file("assets/mdl/models/item/x.json", "{}").writeTo(dir));
        assertTrue(QuickReload.whyFullReload(models).orElseThrow().contains("models"));

        ModJarInfo vanilla = scanner.scan(TestJars.mod("van").clientDist()
                .file("assets/minecraft/lang/en_us.json", "{}").writeTo(dir));
        assertTrue(QuickReload.whyFullReload(vanilla).isPresent());
    }
}
