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
}
