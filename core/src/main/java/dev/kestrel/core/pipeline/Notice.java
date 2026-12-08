package dev.kestrel.core.pipeline;

/** Something the player should be told, shown by the bridge as a toast and written to the log. */
public record Notice(Level level, String message) {
    public enum Level { INFO, WARN, ERROR }
}
