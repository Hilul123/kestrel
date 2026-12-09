package dev.kestrel.neoforge.server;

import net.neoforged.neoforge.common.ModConfigSpec;

/** config/kestrel-common.toml: switches for Kestrel's server-side fixes. */
public final class KestrelConfig {
    private KestrelConfig() {}

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue AI_THROTTLE;
    public static final ModConfigSpec.IntValue AI_DISTANCE;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("mobAi");
        AI_THROTTLE = b.comment("Mobs far from every player think (pathfinding, choosing goals) less often:",
                        "every 2nd tick from 'distance' blocks, every 4th tick from twice that.",
                        "Never for mobs that are fighting, hurt, leashed, ridden or bosses. Toggle in game: /kestrel ai on|off")
                .define("enabled", true);
        AI_DISTANCE = b.comment("Blocks from the nearest player where throttling starts.")
                .defineInRange("distance", 48, 16, 512);
        b.pop();
        SPEC = b.build();
    }
}
