package dev.kestrel.core.pipeline;

import dev.kestrel.core.classify.HotLoadTier;

import java.nio.file.Path;

/**
 * One row of Kestrel's status screen.
 *
 * @param name      display name of the mod (or the file name for unreadable jars)
 * @param jar       the jar in the mods folder
 * @param state     where the jar is in its life cycle this session
 * @param tier      its load tier, if known
 * @param detail    a short human explanation (why it waits, why it failed, ...)
 * @param canUnload true for LIVE mods that Kestrel loaded and can switch off again
 */
public record ModStatus(String name, Path jar, State state, HotLoadTier tier, String detail, boolean canUnload) {
    public enum State {
        /** Loaded by Kestrel this session. */
        LOADED,
        /** Will load by itself when the game reaches a state that allows it (e.g. the title screen). */
        WAITING,
        /** Will load on the next launch. */
        NEXT_LAUNCH,
        /** Can't load (missing dependency, error during loading, ...). */
        FAILED
    }
}
