package dev.kestrel.core;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

/** Builds small synthetic mod jars for tests. */
public final class TestJars {
    private final String modId;
    private String version = "1.0.0";
    private String displayTest = null;
    private boolean clientDist = false;
    private boolean withToml = true;
    private String fmlModType = null;
    private final List<String> refs = new ArrayList<>();
    private final List<String> deps = new ArrayList<>();
    private final List<String> tomlMixins = new ArrayList<>();
    private final Map<String, byte[]> extra = new LinkedHashMap<>();
    private String manifestMixins = null;
    private String subscriberDist = null;

    private TestJars(String modId) { this.modId = modId; }

    public static TestJars mod(String modId) { return new TestJars(modId); }

    public TestJars version(String v) { version = v; return this; }
    public TestJars displayTest(String v) { displayTest = v; return this; }
    public TestJars clientDist() { clientDist = true; return this; }
    /** Adds @EventBusSubscriber(value = dist) to the main class; dist may be null for "both". */
    public TestJars eventSubscriber(String dist) { subscriberDist = dist == null ? "" : dist; return this; }
    /** Makes the mod's class reference this type (internal name). */
    public TestJars references(String internalName) { refs.add(internalName); return this; }
    public TestJars mixin(String cfg) { tomlMixins.add(cfg); return this; }
    public TestJars manifestMixin(String cfg) { manifestMixins = cfg; return this; }
    public TestJars accessTransformer() { extra.put("META-INF/accesstransformer.cfg", "public net.minecraft.Foo bar".getBytes()); return this; }
    public TestJars library(String type) { withToml = false; fmlModType = type; return this; }
    public TestJars file(String path, String content) { extra.put(path, content.getBytes(StandardCharsets.UTF_8)); return this; }
    public TestJars file(String path, byte[] content) { extra.put(path, content); return this; }
    /** type: required/optional/incompatible; side: CLIENT/SERVER/BOTH. */
    public TestJars dependsOn(String id, String type, String range, String side) {
        deps.add("""
                [[dependencies.%s]]
                modId="%s"
                type="%s"
                versionRange="%s"
                side="%s"
                """.formatted(modId, id, type, range, side));
        return this;
    }

    public static String mainClass(String modId) { return "test/" + modId + "/Main"; }

    public Path writeTo(Path dir) throws IOException {
        Files.createDirectories(dir);
        Path jar = dir.resolve(modId + "-" + version + ".jar");
        Manifest mf = new Manifest();
        mf.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        mf.getMainAttributes().putValue("Implementation-Version", version);
        if (manifestMixins != null) mf.getMainAttributes().putValue("MixinConfigs", manifestMixins);
        if (fmlModType != null) mf.getMainAttributes().putValue("FMLModType", fmlModType);
        try (OutputStream os = Files.newOutputStream(jar); JarOutputStream out = new JarOutputStream(os, mf)) {
            if (withToml) put(out, "META-INF/neoforge.mods.toml", toml().getBytes(StandardCharsets.UTF_8));
            put(out, mainClass(modId) + ".class", mainClassBytes());
            for (var e : extra.entrySet()) put(out, e.getKey(), e.getValue());
        }
        return jar;
    }

    private String toml() {
        StringBuilder sb = new StringBuilder("""
                modLoader="javafml"
                loaderVersion="[1,)"
                license="MIT"
                [[mods]]
                modId="%s"
                version="${file.jarVersion}"
                displayName="%s"
                """.formatted(modId, modId.toUpperCase()));
        if (displayTest != null) sb.append("displayTest=\"").append(displayTest).append("\"\n");
        for (String m : tomlMixins) sb.append("[[mixins]]\nconfig=\"").append(m).append("\"\n");
        for (String d : deps) sb.append(d);
        return sb.toString();
    }

    private byte[] mainClassBytes() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, mainClass(modId), null, "java/lang/Object", null);
        AnnotationVisitor av = cw.visitAnnotation("Lnet/neoforged/fml/common/Mod;", true);
        av.visit("value", modId);
        if (clientDist) {
            AnnotationVisitor arr = av.visitArray("dist");
            arr.visitEnum(null, "Lnet/neoforged/api/distmarker/Dist;", "CLIENT");
            arr.visitEnd();
        }
        av.visitEnd();
        if (subscriberDist != null) {
            AnnotationVisitor sub = cw.visitAnnotation("Lnet/neoforged/fml/common/EventBusSubscriber;", true);
            sub.visit("modid", modId);
            if (!subscriberDist.isEmpty()) {
                AnnotationVisitor arr = sub.visitArray("value");
                arr.visitEnum(null, "Lnet/neoforged/api/distmarker/Dist;", subscriberDist);
                arr.visitEnd();
            }
            sub.visitEnd();
        }
        int i = 0;
        for (String r : refs) cw.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "ref" + i++, "L" + r + ";", null, null).visitEnd();
        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        MethodVisitor hello = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "hello", "()Ljava/lang/String;", null, null);
        hello.visitCode();
        hello.visitLdcInsn("hi from " + modId + " " + version);
        hello.visitInsn(Opcodes.ARETURN);
        hello.visitMaxs(0, 0);
        hello.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void put(JarOutputStream out, String name, byte[] data) throws IOException {
        out.putNextEntry(new JarEntry(name));
        out.write(data);
        out.closeEntry();
    }
}
