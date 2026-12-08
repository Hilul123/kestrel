package dev.kestrel.core.at;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Research tool for milestone 4: could a mod that needs a restart <em>only</em> because of its
 * access transformers be hot-loaded anyway, by rewriting the mod's own bytecode instead of the
 * game's? For each AT line it looks at how the mod's classes use the target:
 * <ul>
 * <li><b>unused</b> or <b>covered</b> (another installed mod's AT already opens it) - nothing to do;</li>
 * <li><b>rewrite</b> - the mod only reads/writes the field or calls the method or constructor, which
 *     can be redirected through a private-access MethodHandle when the hot class is defined;</li>
 * <li><b>hard</b> - the mod extends a class, overrides a method or calls a constructor via
 *     {@code super(...)} that the AT opens, or writes a static final field; that needs the game's
 *     class changed, so the mod still needs a restart.</li>
 * </ul>
 * Matching is by name: the game's class hierarchy is not available offline, so a use of an
 * inherited member through a subclass counts as a use when the member name (and descriptor) match.
 */
public final class AtRescueAnalyzer {

    public enum Verdict { UNUSED, COVERED, REWRITE, HARD }

    public record EntryResult(AtEntry entry, Verdict verdict, String why) {}

    public record Report(Path jar, List<EntryResult> entries) {
        public Verdict overall() {
            Verdict worst = Verdict.UNUSED;
            for (EntryResult e : entries) if (e.verdict().ordinal() > worst.ordinal()) worst = e.verdict();
            return worst;
        }

        public long count(Verdict v) {
            return entries.stream().filter(e -> e.verdict() == v).count();
        }

        public String firstHardReason() {
            return entries.stream().filter(e -> e.verdict() == Verdict.HARD).map(EntryResult::why).findFirst().orElse(null);
        }
    }

    /** What the mod's own classes do. */
    static final class Usage {
        final Set<String> ownClasses = new HashSet<>();
        final Map<String, String> superOf = new HashMap<>();
        final Map<String, Set<String>> interfacesOf = new HashMap<>();
        final Map<String, Set<String>> declaredMethods = new HashMap<>();
        /** name -> owners used through, for GET/PUT; key "name" */
        final Set<String> fieldReads = new HashSet<>();
        final Set<String> fieldWrites = new HashSet<>();
        final Set<String> staticFieldWrites = new HashSet<>();
        /** "owner.name" for field uses, to support exact-owner wildcard matching. */
        final Set<String> fieldOwners = new HashSet<>();
        /** "name+desc" invoked; "owner" set for wildcard. */
        final Set<String> methodCalls = new HashSet<>();
        final Set<String> methodOwners = new HashSet<>();
        /** "owner" whose constructor is called with new. */
        final Set<String> constructed = new HashSet<>();
        /** "owner+desc" constructor calls from a subclass constructor (super(...)). */
        final Set<String> superCalls = new HashSet<>();
        final Set<String> typeRefs = new HashSet<>();
    }

    /** Reads AT files and classes from {@code jar}. */
    public static Report analyze(Path jar, List<String> atPaths, Collection<AtEntry> othersInstalled) throws IOException {
        List<AtEntry> entries = new ArrayList<>();
        Usage usage = new Usage();
        try (JarFile jf = new JarFile(jar.toFile())) {
            for (String p : atPaths) {
                JarEntry e = jf.getJarEntry(p);
                if (e == null) continue;
                try (InputStream in = jf.getInputStream(e)) {
                    entries.addAll(AtEntry.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
            var en = jf.entries();
            while (en.hasMoreElements()) {
                JarEntry e = en.nextElement();
                if (!e.getName().endsWith(".class") || e.getName().startsWith("META-INF/")) continue;
                try (InputStream in = jf.getInputStream(e)) {
                    scan(in.readAllBytes(), usage);
                } catch (RuntimeException ignored) {
                    // unusual class file
                }
            }
        }
        return judge(jar, entries, usage, othersInstalled);
    }

    /** Reads only the AT entries of a jar (for building the "installed" set). */
    public static List<AtEntry> entries(Path jar, List<String> atPaths) throws IOException {
        List<AtEntry> out = new ArrayList<>();
        try (JarFile jf = new JarFile(jar.toFile())) {
            for (String p : atPaths) {
                JarEntry e = jf.getJarEntry(p);
                if (e == null) continue;
                try (InputStream in = jf.getInputStream(e)) {
                    out.addAll(AtEntry.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
        }
        return out;
    }

    static Report judge(Path jar, List<AtEntry> entries, Usage u, Collection<AtEntry> others) {
        List<EntryResult> results = new ArrayList<>();
        for (AtEntry at : entries) {
            if (u.ownClasses.contains(at.owner())) {
                results.add(new EntryResult(at, Verdict.UNUSED, "targets the mod's own class"));
                continue;
            }
            EntryResult r = judgeUse(at, u);
            if (r.verdict() != Verdict.UNUSED && others.stream().anyMatch(o -> o.covers(at)))
                r = new EntryResult(at, Verdict.COVERED, "another installed mod's access transformer already opens it");
            results.add(r);
        }
        return new Report(jar, List.copyOf(results));
    }

    private static EntryResult judgeUse(AtEntry at, Usage u) {
        String owner = at.owner();
        String simple = owner.substring(owner.lastIndexOf('/') + 1);
        switch (at.kind()) {
            case CLASS -> {
                for (String c : u.ownClasses)
                    if (owner.equals(u.superOf.get(c)) || u.interfacesOf.getOrDefault(c, Set.of()).contains(owner))
                        return new EntryResult(at, Verdict.HARD, "extends " + simple + ", which only the access transformer opens");
                if (u.typeRefs.contains(owner))
                    return new EntryResult(at, Verdict.REWRITE, "refers to class " + simple);
                return new EntryResult(at, Verdict.UNUSED, "");
            }
            case FIELD -> {
                boolean all = at.member().equals("*");
                boolean read = all ? u.fieldOwners.contains(owner) : u.fieldReads.contains(at.member());
                boolean write = all ? u.fieldOwners.contains(owner) : u.fieldWrites.contains(at.member());
                if (!read && !write) return new EntryResult(at, Verdict.UNUSED, "");
                if (at.finalChange().equals("-f") && !all && u.staticFieldWrites.contains(at.member()))
                    return new EntryResult(at, Verdict.HARD, "writes static final field " + simple + "." + at.member());
                return new EntryResult(at, Verdict.REWRITE, (write ? "writes " : "reads ") + simple + "." + at.member());
            }
            default -> {
                boolean all = at.desc().isEmpty();
                for (String c : u.ownClasses) {
                    if (!owner.equals(u.superOf.get(c))) continue;
                    Set<String> declared = u.declaredMethods.getOrDefault(c, Set.of());
                    if (at.isConstructor()) {
                        if (u.superCalls.contains(owner + at.desc()) || all && u.superCalls.stream().anyMatch(s -> s.startsWith(owner + "(")))
                            return new EntryResult(at, Verdict.HARD, "subclasses " + simple + " through a constructor only the access transformer opens");
                    } else if (all ? declared.stream().anyMatch(d -> !d.startsWith("<")) : declared.contains(at.member() + at.desc())) {
                        return new EntryResult(at, Verdict.HARD, "overrides " + simple + "." + at.member() + ", which only the access transformer opens");
                    }
                }
                if (at.isConstructor()) {
                    if (u.constructed.contains(owner)) return new EntryResult(at, Verdict.REWRITE, "creates " + simple);
                    return new EntryResult(at, Verdict.UNUSED, "");
                }
                boolean used = all ? u.methodOwners.contains(owner) : u.methodCalls.contains(at.member() + at.desc());
                return used ? new EntryResult(at, Verdict.REWRITE, "calls " + simple + "." + at.member())
                        : new EntryResult(at, Verdict.UNUSED, "");
            }
        }
    }

    static void scan(byte[] bytes, Usage u) {
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            String name;
            String superName;

            @Override
            public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                this.name = name;
                this.superName = superName;
                u.ownClasses.add(name);
                if (superName != null) {
                    u.superOf.put(name, superName);
                    u.typeRefs.add(superName);
                }
                if (interfaces != null) {
                    u.interfacesOf.put(name, Set.of(interfaces));
                    u.typeRefs.addAll(List.of(interfaces));
                }
            }

            @Override
            public FieldVisitor visitField(int access, String n, String desc, String sig, Object value) {
                ref(Type.getType(desc));
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int access, String mName, String mDesc, String sig, String[] exceptions) {
                u.declaredMethods.computeIfAbsent(name, k -> new HashSet<>()).add(mName + mDesc);
                boolean ctor = mName.equals("<init>");
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fName, String fDesc) {
                        u.fieldOwners.add(owner);
                        switch (opcode) {
                            case Opcodes.GETFIELD, Opcodes.GETSTATIC -> u.fieldReads.add(fName);
                            case Opcodes.PUTSTATIC -> { u.fieldWrites.add(fName); u.staticFieldWrites.add(fName); }
                            default -> u.fieldWrites.add(fName);
                        }
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String n, String d, boolean itf) {
                        if (n.equals("<init>")) {
                            if (ctor && opcode == Opcodes.INVOKESPECIAL && owner.equals(superName)) u.superCalls.add(owner + d);
                            else u.constructed.add(owner);
                        } else {
                            u.methodCalls.add(n + d);
                            u.methodOwners.add(owner);
                        }
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        u.typeRefs.add(type);
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        if (value instanceof Type t) ref(t);
                        if (value instanceof Handle h) u.methodCalls.add(h.getName() + h.getDesc());
                    }

                    @Override
                    public void visitInvokeDynamicInsn(String n, String d, Handle bsm, Object... args) {
                        for (Object a : args) {
                            if (a instanceof Handle h) {
                                if (h.getName().equals("<init>")) u.constructed.add(h.getOwner());
                                else {
                                    u.methodCalls.add(h.getName() + h.getDesc());
                                    u.methodOwners.add(h.getOwner());
                                }
                            }
                        }
                    }
                };
            }

            private void ref(Type t) {
                if (t.getSort() == Type.ARRAY) t = t.getElementType();
                if (t.getSort() == Type.OBJECT) u.typeRefs.add(t.getInternalName());
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }
}
