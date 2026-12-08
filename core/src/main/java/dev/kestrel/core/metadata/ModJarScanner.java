package dev.kestrel.core.metadata;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.toml.TomlParser;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Reads a mod jar without loading any of its classes: parses neoforge.mods.toml, finds
 * mixins / access transformers / coremods / loader services, and records every type the
 * mod's bytecode references. Safe to call from any worker thread.
 */
public final class ModJarScanner {

    public static final String MODS_TOML = "META-INF/neoforge.mods.toml";
    private static final String MOD_ANNOTATION = "Lnet/neoforged/fml/common/Mod;";
    private static final String SUBSCRIBER_ANNOTATION = "Lnet/neoforged/fml/common/EventBusSubscriber;";
    /** Service interfaces whose presence means the jar hooks into the loader itself. */
    private static final List<String> LOADER_SPI_PREFIXES = List.of(
            "META-INF/services/net.neoforged.neoforgespi.",
            "META-INF/services/net.neoforged.fml.",
            "META-INF/services/cpw.mods.modlauncher.",
            "META-INF/services/org.spongepowered.asm.");

    public ModJarInfo scan(Path jar) throws IOException {
        try (JarFile jf = new JarFile(jar.toFile())) {
            Manifest manifest = jf.getManifest();
            Attributes attrs = manifest != null ? manifest.getMainAttributes() : new Attributes();

            List<String> mixins = new ArrayList<>();
            String manifestMixins = attrs.getValue("MixinConfigs");
            if (manifestMixins != null) {
                for (String s : manifestMixins.split(",")) if (!s.isBlank()) mixins.add(s.trim());
            }

            List<String> ats = new ArrayList<>();
            // NeoForge loads META-INF/accesstransformer.cfg by default even without a mods.toml entry.
            if (hasRules(jf, "META-INF/accesstransformer.cfg")) ats.add("META-INF/accesstransformer.cfg");

            boolean coremods = jf.getEntry("META-INF/coremods.json") != null;
            List<String> services = new ArrayList<>();
            List<String> nested = readJarJar(jf);

            String jarType = attrs.getValue("FMLModType");
            String modLoader = null;
            List<ModEntry> mods = List.of();

            JarEntry tomlEntry = jf.getJarEntry(MODS_TOML);
            if (tomlEntry != null) {
                jarType = "MOD";
                Config toml;
                try (var r = new InputStreamReader(jf.getInputStream(tomlEntry), StandardCharsets.UTF_8)) {
                    toml = new TomlParser().parse(r);
                }
                modLoader = toml.get("modLoader");
                String jarVersion = attrs.getValue("Implementation-Version");
                mods = readMods(toml, jarVersion);
                for (Config m : listOf(toml, "mixins")) {
                    String cfg = m.get("config");
                    if (cfg != null && !mixins.contains(cfg)) mixins.add(cfg);
                }
                for (Config a : listOf(toml, "accessTransformers")) {
                    String f = a.get("file");
                    if (f != null && !ats.contains(f) && hasRules(jf, f)) ats.add(f);
                }
            } else if (jarType == null) {
                jarType = "LIBRARY"; // plain jar with no FML metadata
            }

            Set<String> refs = new HashSet<>();
            Map<String, Set<String>> entrypoints = new HashMap<>();
            int classCount = 0;
            boolean dataFiles = false;
            boolean assets = false;
            Set<String> assetDirs = new TreeSet<>();
            List<EntryClass> entryClasses = new ArrayList<>();
            List<EntryClass> subscribers = new ArrayList<>();
            Enumeration<JarEntry> en = jf.entries();
            while (en.hasMoreElements()) {
                JarEntry e = en.nextElement();
                String name = e.getName();
                if (name.endsWith(".class") && !name.startsWith("META-INF/")) {
                    classCount++;
                    try (InputStream in = jf.getInputStream(e)) {
                        scanClass(in.readAllBytes(), refs, entrypoints, entryClasses, subscribers);
                    } catch (RuntimeException badClass) {
                        // Obfuscated or unusual class files should not stop the scan.
                    }
                } else if (!e.isDirectory()) {
                    if (name.startsWith("data/")) dataFiles = true;
                    if (name.startsWith("assets/")) {
                        assets = true;
                        assetDirs.add(assetDir(name));
                    }
                    for (String p : LOADER_SPI_PREFIXES) {
                        if (name.startsWith(p)) {
                            services.add(name.substring("META-INF/services/".length()));
                            break;
                        }
                    }
                }
            }

            return new ModJarInfo(jar, jarType, modLoader, mods, List.copyOf(mixins), List.copyOf(ats),
                    coremods, List.copyOf(services), nested, dataFiles, assets, Set.copyOf(assetDirs),
                    new BytecodeFacts(Set.copyOf(refs), Map.copyOf(entrypoints), List.copyOf(entryClasses),
                            List.copyOf(subscribers), classCount));
        }
    }

    private static List<ModEntry> readMods(Config toml, String jarVersion) {
        List<ModEntry> out = new ArrayList<>();
        for (Config m : listOf(toml, "mods")) {
            String id = m.get("modId");
            if (id == null) continue;
            String version = m.getOrElse("version", "1");
            if (version.contains("${file.jarVersion}")) {
                version = jarVersion != null ? version.replace("${file.jarVersion}", jarVersion) : "0.0NONE";
            }
            List<DependencyInfo> deps = new ArrayList<>();
            for (Config d : listOf(toml, List.of("dependencies", id))) {
                String type = d.get("type");
                if (type == null) {
                    // Pre-FML-2 metadata used mandatory=true/false.
                    Object mandatory = d.get("mandatory");
                    type = Boolean.TRUE.equals(mandatory) ? "required" : "optional";
                }
                deps.add(new DependencyInfo(d.get("modId"), type, d.getOrElse("versionRange", ""),
                        Side.parse(d.get("side"))));
            }
            out.add(new ModEntry(id, version, m.get("displayName"), m.getOrElse("displayTest", "MATCH_VERSION"),
                    List.copyOf(deps)));
        }
        return out;
    }

    /** An access transformer file only matters if it has at least one rule (many mods ship an empty template). */
    static boolean hasRules(JarFile jf, String path) throws IOException {
        JarEntry e = jf.getJarEntry(path);
        if (e == null) return false;
        try (var r = new java.io.BufferedReader(new InputStreamReader(jf.getInputStream(e), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                int hash = line.indexOf('#');
                if (hash >= 0) line = line.substring(0, hash);
                if (!line.isBlank()) return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static List<Config> listOf(Config c, Object path) {
        Object v = path instanceof List<?> l ? c.get((List<String>) l) : c.get((String) path);
        if (v instanceof List<?> list) {
            List<Config> out = new ArrayList<>();
            for (Object o : list) if (o instanceof Config cfg) out.add(cfg);
            return out;
        }
        return List.of();
    }

    private static List<String> readJarJar(JarFile jf) throws IOException {
        JarEntry meta = jf.getJarEntry("META-INF/jarjar/metadata.json");
        if (meta == null) return List.of();
        List<String> out = new ArrayList<>();
        try (var r = new InputStreamReader(jf.getInputStream(meta), StandardCharsets.UTF_8)) {
            JsonElement root = JsonParser.parseReader(r);
            JsonArray jars = root.isJsonObject() ? root.getAsJsonObject().getAsJsonArray("jars") : null;
            if (jars != null) {
                for (JsonElement j : jars) {
                    JsonObject o = j.getAsJsonObject();
                    if (o.has("path")) out.add(o.get("path").getAsString());
                }
            }
        } catch (RuntimeException malformed) {
            throw new UncheckedIOException(new IOException("Malformed jarjar metadata in " + jf.getName(), malformed));
        }
        return List.copyOf(out);
    }

    /** Collects every referenced type (via a recording remapper), @Mod and @EventBusSubscriber classes. */
    static void scanClass(byte[] bytes, Set<String> refs, Map<String, Set<String>> entrypoints,
                          List<EntryClass> entryClasses, List<EntryClass> subscribers) {
        ClassReader reader = new ClassReader(bytes);
        String self = reader.getClassName();
        Remapper recorder = new Remapper() {
            @Override
            public String map(String internalName) {
                if (!internalName.equals(self)) refs.add(internalName);
                return internalName;
            }
        };
        ClassVisitor finder = new ClassVisitor(Opcodes.ASM9) {
            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                boolean isMod = MOD_ANNOTATION.equals(descriptor);
                boolean isSubscriber = SUBSCRIBER_ANNOTATION.equals(descriptor);
                if (!isMod && !isSubscriber) return null;
                Set<String> dists = new LinkedHashSet<>();
                String[] modId = new String[1];
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(String name, Object value) {
                        // @Mod("id") uses "value"; @EventBusSubscriber uses "modid".
                        if ((isMod && "value".equals(name)) || (isSubscriber && "modid".equals(name))) modId[0] = (String) value;
                    }

                    @Override
                    public AnnotationVisitor visitArray(String name) {
                        // @Mod(dist = ...) and @EventBusSubscriber(value = ...) list the dists.
                        if (!(isMod ? "dist" : "value").equals(name)) return null;
                        return new AnnotationVisitor(Opcodes.ASM9) {
                            @Override
                            public void visitEnum(String n, String desc, String value) { dists.add(value); }
                        };
                    }

                    @Override
                    public void visitEnd() {
                        EntryClass ec = new EntryClass(self.replace('/', '.'), modId[0], Set.copyOf(dists));
                        if (isMod) {
                            entrypoints.put(self, dists);
                            entryClasses.add(ec);
                        } else {
                            subscribers.add(ec);
                        }
                    }
                };
            }
        };
        reader.accept(new ClassRemapper(finder, recorder), ClassReader.SKIP_FRAMES);
    }

    /**
     * "namespace/folder" for a file under assets/, keeping up to three folder levels
     * (e.g. "zoom/textures/gui/sprites"); "namespace/" for files directly in the namespace.
     */
    static String assetDir(String entry) {
        String[] parts = entry.split("/");
        if (parts.length < 3) return "";
        StringBuilder sb = new StringBuilder(parts[1]).append('/');
        int folders = Math.min(parts.length - 3, 3);
        for (int i = 0; i < folders; i++) sb.append(i == 0 ? "" : "/").append(parts[2 + i]);
        return sb.toString();
    }
}
