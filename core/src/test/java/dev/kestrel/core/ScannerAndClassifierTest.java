package dev.kestrel.core;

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
    void displayTestAloneMarksClientOnly() throws Exception {
        Classification c = classify(TestJars.mod("hud").displayTest("IGNORE_ALL_VERSION"));
        assertEquals(HotLoadTier.LIVE, c.tier(), c.reasons().toString());
    }

    @Test
    void registryContentNeedsTitleScreen() throws Exception {
        Classification c = classify(TestJars.mod("blocks").references(NF + "registries/DeferredRegister$Blocks"));
        assertEquals(HotLoadTier.MAIN_MENU, c.tier());
        assertTrue(c.reasons().contains("adds blocks"), c.reasons().toString());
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
}
