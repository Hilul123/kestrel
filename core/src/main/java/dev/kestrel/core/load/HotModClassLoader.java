package dev.kestrel.core.load;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * One class loader per hot-loaded jar. Its parent is the game's own loader (Minecraft,
 * NeoForge and every startup mod); hot-loaded mods it depends on are consulted after that.
 * Nothing else points at it, so when the mod is unloaded and its listeners are removed the
 * whole loader can be garbage collected.
 *
 * <p>Startup mods can never see hot-loaded classes. That is the main reason a hot-loaded
 * jar can never be a dependency of something that was loaded at startup.
 */
public final class HotModClassLoader extends URLClassLoader {
    static { ClassLoader.registerAsParallelCapable(); }

    private final String label;
    private final Path jar;
    private final List<HotModClassLoader> peers = new CopyOnWriteArrayList<>();

    private HotModClassLoader(String label, Path jar, URL[] urls, ClassLoader parent) {
        super("kestrel:" + label, urls, parent);
        this.label = label;
        this.jar = jar;
    }

    /**
     * @param nestedCacheDir where jar-in-jar libraries get unpacked (each loader gets its own subfolder)
     */
    public static HotModClassLoader create(String label, Path jar, List<String> nestedJars, Path nestedCacheDir,
                                           ClassLoader gameLoader) throws IOException {
        List<URL> urls = new ArrayList<>();
        urls.add(toUrl(jar));
        if (!nestedJars.isEmpty()) {
            Path dir = Files.createDirectories(nestedCacheDir.resolve(label + "-" + System.nanoTime()));
            try (JarFile jf = new JarFile(jar.toFile())) {
                for (String nested : nestedJars) {
                    JarEntry e = jf.getJarEntry(nested);
                    if (e == null) continue;
                    Path out = dir.resolve(Path.of(nested).getFileName().toString());
                    try (InputStream in = jf.getInputStream(e)) {
                        Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                    }
                    urls.add(toUrl(out));
                }
            }
        }
        return new HotModClassLoader(label, jar, urls.toArray(URL[]::new), gameLoader);
    }

    public void addPeer(HotModClassLoader dependency) { peers.add(dependency); }

    public String label() { return label; }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        try {
            return super.findClass(name);
        } catch (ClassNotFoundException notHere) {
            for (HotModClassLoader peer : peers) {
                try {
                    return peer.loadClass(name);
                } catch (ClassNotFoundException ignored) {
                    // try next peer
                }
            }
            throw notHere;
        }
    }

    /**
     * Defines (but does not initialise) every class in the jar. Meant to run on a worker
     * thread so the main thread never pays for class parsing and verification when the mod
     * is switched on. Classes that fail (for example, optional integrations whose target mod
     * is absent) are reported, not thrown.
     */
    public PreloadResult preloadAll() throws IOException {
        int ok = 0;
        List<String> failed = new ArrayList<>();
        try (JarFile jf = new JarFile(jar.toFile())) {
            Enumeration<JarEntry> en = jf.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (!n.endsWith(".class") || n.startsWith("META-INF/") || n.endsWith("module-info.class")) continue;
                String cls = n.substring(0, n.length() - 6).replace('/', '.');
                try {
                    Class.forName(cls, false, this);
                    ok++;
                } catch (ClassNotFoundException | LinkageError e) {
                    failed.add(cls + ": " + e);
                }
            }
        }
        return new PreloadResult(ok, List.copyOf(failed));
    }

    public record PreloadResult(int defined, List<String> failed) {}

    /** Lets callers check, after unloading, that nothing kept the mod's classes alive. */
    public WeakReference<ClassLoader> weakRef() { return new WeakReference<>(this); }

    private static URL toUrl(Path p) throws MalformedURLException { return p.toUri().toURL(); }
}
