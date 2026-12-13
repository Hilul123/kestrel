package dev.kestrel.core.profile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Time recorded as a call tree, for flamegraphs: each {@link #enter} pushes a path of frames
 * (for example event, mod, listener) under whatever is running now, and {@link #exit} adds
 * the elapsed time to all of them. A listener that fires another event gets that event's
 * listeners as its children, so own ("self") time is always total minus children.
 * <p>
 * Not thread-safe: record from one thread only (the profiled thread) and read on that thread
 * or after recording has stopped.
 */
public final class CallTree {
    public static final class Node {
        private final String name;
        private final Node parent;
        private final Map<String, Node> children = new LinkedHashMap<>(4);
        private long total;
        private long calls;

        Node(String name, Node parent) {
            this.name = name;
            this.parent = parent;
        }

        Node child(String n) {
            Node c = children.get(n);
            if (c == null) children.put(n, c = new Node(n, this));
            return c;
        }

        public String name() {
            return name;
        }

        public Node parent() {
            return parent;
        }

        public List<Node> children() {
            return new ArrayList<>(children.values());
        }

        public long totalNanos() {
            return total;
        }

        public long selfNanos() {
            long s = total;
            for (Node c : children.values()) s -= c.total;
            return Math.max(0, s);
        }

        public long calls() {
            return calls;
        }

        public int depth() {
            int d = 0;
            for (Node p = parent; p != null; p = p.parent) d++;
            return d;
        }

        /** Names from below the root down to this node. */
        public List<String> path() {
            List<String> out = new ArrayList<>();
            for (Node n = this; n.parent != null; n = n.parent) out.add(0, n.name);
            return out;
        }
    }

    private static final int MAX_FRAMES = 128;

    private final Node root;
    private Node current;
    private final Node[] frameStart = new Node[MAX_FRAMES];
    private final Node[] frameLeaf = new Node[MAX_FRAMES];
    private final long[] frameTime = new long[MAX_FRAMES];
    private int frames;
    private int overflow;

    public CallTree(String rootName) {
        root = new Node(rootName, null);
        current = root;
    }

    public Node root() {
        return root;
    }

    /** Starts a timed call below what is running now. Always pair with {@link #exit}. */
    public void enter(String... path) {
        enterAt(System.nanoTime(), path);
    }

    /**
     * Like {@link #enter(String...)} with the path (event, mod, listener), but remembers the resolved node in
     * {@code cache} (a 3-element array owned by one caller) so repeated calls from the same place skip the lookups.
     */
    public void enter3(Object[] cache, String event, String mod, String label) {
        long now = System.nanoTime();
        if (frames >= MAX_FRAMES) {
            overflow++;
            return;
        }
        Node before = current;
        Node n;
        if (cache[0] == before && event.equals(cache[2])) {
            n = (Node) cache[1];
        } else {
            n = before.child(event).child(mod).child(label);
            cache[0] = before;
            cache[1] = n;
            cache[2] = event;
        }
        frameStart[frames] = before;
        frameLeaf[frames] = n;
        frameTime[frames] = now;
        frames++;
        current = n;
    }

    public void exit() {
        exitAt(System.nanoTime());
    }

    void enterAt(long now, String... path) {
        if (frames >= MAX_FRAMES) {
            overflow++;
            return;
        }
        Node before = current;
        Node n = current;
        for (String p : path) n = n.child(p);
        frameStart[frames] = before;
        frameLeaf[frames] = n;
        frameTime[frames] = now;
        frames++;
        current = n;
    }

    void exitAt(long now) {
        if (overflow > 0) {
            overflow--;
            return;
        }
        if (frames == 0) return;
        frames--;
        long elapsed = now - frameTime[frames];
        Node stop = frameStart[frames];
        for (Node n = frameLeaf[frames]; n != stop && n != null; n = n.parent) {
            n.total += elapsed;
            n.calls++;
        }
        current = stop;
        frameStart[frames] = frameLeaf[frames] = null;
        if (frames == 0) {
            root.total += elapsed;
            root.calls++;
        }
    }

    /** All nodes, depth first. */
    public List<Node> nodes() {
        List<Node> out = new ArrayList<>();
        collect(root, out);
        return out;
    }

    private static void collect(Node n, List<Node> out) {
        out.add(n);
        for (Node c : n.children.values()) collect(c, out);
    }
}
