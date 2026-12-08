package dev.kestrel.core.pipeline;

import dev.kestrel.core.classify.HotLoadTier;

/** Where the player is, which decides what can be loaded right now. */
public enum GameState {
    /** Game still starting or a resource reload is running: wait. */
    LOADING,
    /** Title screen or another menu with no world and no server connection. */
    MAIN_MENU,
    /** In a singleplayer world (integrated server running). */
    IN_WORLD,
    /** Connected to a remote server. */
    ON_SERVER;

    public boolean allows(HotLoadTier tier) {
        return switch (this) {
            case LOADING -> false;
            case MAIN_MENU -> tier != HotLoadTier.RESTART;
            case IN_WORLD, ON_SERVER -> tier == HotLoadTier.LIVE;
        };
    }
}
