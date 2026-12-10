package dev.kestrel.core.server;

/**
 * Decides how often a mob far from every player runs its AI. Mobs near a player think every
 * tick; from {@code startDistance} blocks every 2nd tick, from twice that every 4th tick.
 * Mobs are spread over ticks by their id so the work is even.
 */
public final class AiThrottle {
    private AiThrottle() {}

    /** How many ticks apart the AI runs: 1 (every tick), 2 or 4. */
    public static int interval(double nearestPlayerDistSq, double startDistance) {
        if (startDistance <= 0) return 1;
        double far = startDistance * 2;
        if (nearestPlayerDistSq >= far * far) return 4;
        if (nearestPlayerDistSq >= startDistance * startDistance) return 2;
        return 1;
    }

    /** True if the mob's AI should be skipped this tick. */
    public static boolean skip(long gameTime, int entityId, int interval) {
        return interval > 1 && Math.floorMod(gameTime + entityId, interval) != 0;
    }
}
