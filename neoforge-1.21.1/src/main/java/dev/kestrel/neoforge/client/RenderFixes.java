package dev.kestrel.neoforge.client;

/**
 * Client render fixes for specific mods. Each one only skips work whose result isn't shown,
 * so nothing looks different. Switch: config/kestrel-common.toml, section clientFixes.
 */
public final class RenderFixes {
    private RenderFixes() {}

    // ---- Ars Nouveau: sky blocks ----
    // Ars draws the whole sky, clouds and rain a second time every frame into a texture that only
    // its sky blocks (Skyweave) show. Kestrel only does that while a sky block was drawn recently.

    public static volatile boolean arsSky = true;
    /** Frames a sky block may go unseen before the sky texture stops updating. */
    private static final int ARS_GRACE_FRAMES = 20;
    private static long frame;
    private static long lastSkyBlockFrame = -1_000;
    public static long arsSkipped;

    /** Called from Ars's AFTER_SKY pass, once per frame. Returns false to skip the sky texture. */
    public static boolean arsSkyNeeded() {
        frame++;
        if (!arsSky) return true;
        if (frame - lastSkyBlockFrame <= ARS_GRACE_FRAMES) return true;
        arsSkipped++;
        return false;
    }

    /** A sky block face is being drawn this frame. */
    public static void arsSkyBlockDrawn() {
        lastSkyBlockFrame = frame;
    }

    // ---- frame counter (RenderFrameEvent.Pre) ----
    private static long renderFrame;

    public static void newFrame() {
        renderFrame++;
    }

    // ---- Reliquified Artifacts: night vision goggles fog ----
    // Its fog listener looks through all your relic slots on every fog event (about 8 per frame).
    // Whether the goggles are on and enabled only changes between ticks, so Kestrel asks once per tick.

    public static volatile boolean goggleFog = true;
    private static Object goggleOwner;
    private static long goggleTick = Long.MIN_VALUE;
    private static boolean goggleActive;

    /** Returns true if the goggles listener has to run for this event. Remembers its answer for the rest of the tick. */
    public static boolean goggleFogNeeded(Object player, long gameTime) {
        if (!goggleFog) return true;
        if (player != goggleOwner || gameTime != goggleTick) return true; // first event this tick: ask the mod
        return goggleActive;
    }

    /** After the listener ran on the first event of a tick: it cancels the event exactly when the goggles are active. */
    public static void goggleFogResult(Object player, long gameTime, boolean wasCancelled, boolean nowCancelled) {
        if (wasCancelled) {
            goggleOwner = null; // someone else cancelled first: can't tell, ask again next time
            return;
        }
        goggleOwner = player;
        goggleTick = gameTime;
        goggleActive = nowCancelled;
    }

    // ---- Mahou Tsukai: entity list copies ----
    // Two of its world renderers each copy every loaded entity into a new set, twice, every frame.
    // Kestrel builds that set once per frame and hands both the same one (they only read it).

    public static volatile boolean mahouEntities = true;
    private static Object mahouLevel;
    private static long mahouFrame = -1;
    private static java.util.HashSet<net.minecraft.world.entity.Entity> mahouSet;

    public static java.util.HashSet<net.minecraft.world.entity.Entity> mahouEntities(net.minecraft.client.multiplayer.ClientLevel level,
            java.util.function.Supplier<java.util.HashSet<net.minecraft.world.entity.Entity>> original) {
        if (!mahouEntities || level == null) return original.get();
        if (level != mahouLevel || renderFrame != mahouFrame || mahouSet == null) {
            java.util.HashSet<net.minecraft.world.entity.Entity> set = new java.util.HashSet<>();
            for (net.minecraft.world.entity.Entity e : level.entitiesForRendering()) set.add(e);
            mahouSet = set;
            mahouLevel = level;
            mahouFrame = renderFrame;
        }
        return mahouSet;
    }

    // ---- MFFS: force field glitch post-processing ----
    // Every frame MFFS clears a full-screen texture and runs a full-screen shader pass for the
    // projector "glitch" effect, also when nothing was drawn into it. Kestrel skips both while
    // the texture is still empty.

    public static volatile boolean mffsGlitch = true;
    public static Object mffsTarget;
    public static boolean mffsDirty = true;
    public static boolean mffsClearing;

    /** Vanilla RenderTarget.bindWrite hook: something is drawing into MFFS's glitch texture. */
    public static void boundForWrite(Object target) {
        if (target == mffsTarget && !mffsClearing) mffsDirty = true;
    }
}
