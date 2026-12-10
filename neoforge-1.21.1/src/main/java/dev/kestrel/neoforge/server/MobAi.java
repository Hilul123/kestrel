package dev.kestrel.neoforge.server;

import dev.kestrel.core.server.AiThrottle;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.Tags;

/** The far-mob AI throttle: called from {@code MobAiMixin} at the start of every mob's AI step. */
public final class MobAi {
    private MobAi() {}

    static volatile boolean enabled = true;
    static volatile int distance = 48;
    /** Skipped AI steps since the last profile started (server thread only). */
    static long skipped;

    static void reloadConfig() {
        try {
            enabled = KestrelConfig.on(KestrelConfig.AI_THROTTLE);
            distance = KestrelConfig.AI_DISTANCE.get();
        } catch (IllegalStateException notLoaded) {
            // config not loaded yet: keep defaults
        }
    }

    static void setEnabled(boolean on) {
        enabled = on;
        try {
            KestrelConfig.AI_THROTTLE.set(on);
            KestrelConfig.AI_THROTTLE.save();
        } catch (IllegalStateException notLoaded) {
            // only for this session
        }
    }

    /** True if this mob's AI step should be skipped this tick. */
    public static boolean skip(Mob mob) {
        if (!enabled) return false;
        Level level = mob.level();
        if (level.isClientSide()) return false;
        if (mob.getTarget() != null || mob.hurtTime > 0 || mob.getLastHurtByMob() != null
                || mob.isLeashed() || mob.isPassenger() || mob.isVehicle()
                || mob.getType().is(Tags.EntityTypes.BOSSES)) return false;
        double nearest = Double.MAX_VALUE;
        for (Player p : level.players()) {
            double d = p.distanceToSqr(mob);
            if (d < nearest) nearest = d;
        }
        int interval = AiThrottle.interval(nearest, distance);
        if (!AiThrottle.skip(level.getGameTime(), mob.getId(), interval)) return false;
        skipped++;
        return true;
    }
}
