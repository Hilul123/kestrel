package dev.kestrel.core.classify;

/**
 * How late a mod can be loaded. Ordered from most to least flexible.
 */
public enum HotLoadTier {
    /** Client-only and self-contained: can be loaded (and unloaded) while in a world or on a server. */
    LIVE,
    /** Adds game content or network channels: can be loaded from the title screen without relaunching. */
    MAIN_MENU,
    /** Changes how classes are transformed or how the loader works: needs a game restart. */
    RESTART;

    public HotLoadTier atLeast(HotLoadTier other) {
        return this.ordinal() >= other.ordinal() ? this : other;
    }
}
