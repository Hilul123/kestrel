package dev.kestrel.core.server;

/** How many threads Kestrel's world generation pool gets. */
public final class WorkerCount {
    private WorkerCount() {}

    /**
     * Leaves cores free for the threads that must never wait: the server thread, and in
     * singleplayer also the client's render thread and its chunk mesh builders.
     *
     * @param configured 0 = automatic, otherwise used as is (at least 1)
     */
    public static int worldgenThreads(int configured, int cores, boolean withClient) {
        if (configured > 0) return configured;
        int keep = withClient ? 3 : 2;
        return Math.max(1, cores - keep);
    }
}
