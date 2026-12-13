package dev.kestrel.neoforge.server;

import net.neoforged.neoforge.common.ModConfigSpec;

/** config/kestrel-common.toml: switches for Kestrel's server-side fixes. */
public final class KestrelConfig {
    private KestrelConfig() {}

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue MASTER;
    public static final ModConfigSpec.BooleanValue SPIKES;
    public static final ModConfigSpec.BooleanValue PREDICT;
    public static final ModConfigSpec.BooleanValue SAVE_BUDGET;
    public static final ModConfigSpec.BooleanValue EDGE_GUARD;
    public static final ModConfigSpec.IntValue SAVE_BUDGET_MS;
    public static final ModConfigSpec.BooleanValue FRAME_GUARD;
    public static final ModConfigSpec.IntValue PREDICT_SECONDS;
    public static final ModConfigSpec.IntValue PREDICT_MAX_PENDING;
    public static final ModConfigSpec.DoubleValue PREDICT_MIN_SPEED;
    public static final ModConfigSpec.IntValue SPIKE_MS;
    public static final ModConfigSpec.IntValue SPIKE_SAMPLE_MS;
    public static final ModConfigSpec.BooleanValue AI_THROTTLE;
    public static final ModConfigSpec.IntValue AI_DISTANCE;
    public static final ModConfigSpec.BooleanValue PARALLEL_WORLDGEN;
    public static final ModConfigSpec.BooleanValue PARALLEL_STRUCTURE_STARTS;
    public static final ModConfigSpec.BooleanValue PARALLEL_FEATURES;
    public static final ModConfigSpec.IntValue WORLDGEN_THREADS;
    public static final ModConfigSpec.IntValue CHUNK_LOADS;
    public static final ModConfigSpec.BooleanValue FAST_STRUCTURE_LAYOUTS;
    public static final ModConfigSpec.IntValue STRUCTURE_PIECE_CHECKS;
    public static final ModConfigSpec.BooleanValue STRUCTURE_UPGRADE_CACHE;
    public static final ModConfigSpec.BooleanValue KEEP_TEMPLATES;
    public static final ModConfigSpec.BooleanValue HEIGHT_CACHE;
    public static final ModConfigSpec.BooleanValue FLAMINGO_SLOTS;
    public static final ModConfigSpec.BooleanValue RELICS_LOOKUP;
    public static final ModConfigSpec.BooleanValue DRACONIC_MOBS;
    public static final ModConfigSpec.BooleanValue UTILITARIAN_POI;
    public static final ModConfigSpec.BooleanValue TF_SPAWN_CACHE;
    public static final ModConfigSpec.BooleanValue XYCRAFT_IDLE;
    public static final ModConfigSpec.BooleanValue COSMETIC_ASYNC_SAVE;
    public static final ModConfigSpec.BooleanValue AETHER_CAPE;
    public static final ModConfigSpec.BooleanValue ARS_SKY;
    public static final ModConfigSpec.BooleanValue JEI_BACKGROUND;
    public static final ModConfigSpec.BooleanValue GOGGLE_FOG;
    public static final ModConfigSpec.BooleanValue MAHOU_ENTITIES;
    public static final ModConfigSpec.BooleanValue MFFS_GLITCH;
    public static final ModConfigSpec.BooleanValue KUBEJS_HIGHLIGHT;
    public static final ModConfigSpec.BooleanValue SERVER_INFO;
    public static final ModConfigSpec.IntValue FACTORY_RANGE;
    public static final ModConfigSpec.BooleanValue SERVER_INFO_OPS_ONLY;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("general");
        MASTER = b.comment("Master switch. false = Kestrel does nothing: every fix, cache and hot-loading is off and it writes no files.",
                        "Takes effect at once for most things; after a restart Kestrel doesn't even hook into the game (no mixins).",
                        "Server: /kestrel power on|off (owner only).")
                .define("enabled", true);
        b.pop();
        b.push("mobAi");
        AI_THROTTLE = b.comment("Mobs far from every player think (pathfinding, choosing goals) less often:",
                        "every 2nd tick from 'distance' blocks, every 4th tick from twice that.",
                        "Never for mobs that are fighting, hurt, leashed, ridden or bosses. Toggle in game: /kestrel ai on|off")
                .define("enabled", true);
        AI_DISTANCE = b.comment("Blocks from the nearest player where throttling starts.")
                .defineInRange("distance", 48, 16, 512);
        b.pop();
        b.push("worldgen");
        PARALLEL_WORLDGEN = b.comment("Generate several chunks at once: structure starts, surface and carvers run on all worker",
                        "threads instead of one chunk at a time (vanilla already does this for terrain noise).",
                        "Toggle in game: /kestrel worldgen on|off")
                .define("parallelSteps", true);
        PARALLEL_STRUCTURE_STARTS = b.comment("Include structure starts (structure layout). Turn off if a structure mod misbehaves.")
                .define("parallelStructureStarts", true);
        PARALLEL_FEATURES = b.comment("EXPERIMENTAL: also run features (trees, ores, structure blocks) in parallel, for chunks",
                        "whose 3x3 areas don't touch. Faster, but a mod whose features aren't thread-safe could misbehave.",
                        "Toggle in game: /kestrel worldgen features on|off")
                .define("parallelFeatures", false);
        WORLDGEN_THREADS = b.comment("Threads for Kestrel's parallel world generation. 0 = automatic: all cores but 3 in",
                        "singleplayer (server, client render, chunk meshes), all but 2 on a dedicated server. Needs a restart.")
                .defineInRange("threads", 0, 0, 64);
        CHUNK_LOADS = b.comment("How many chunks around players may load or generate at once. Vanilla: 4.",
                        "0 = automatic (4 per worldgen thread) while parallelSteps is on. Needs a world reload.")
                .defineInRange("chunksAtOnce", 0, 0, 256);
        b.pop();
        b.push("structures");
        FAST_STRUCTURE_LAYOUTS = b.comment("Fast jigsaw layouts (villages, outposts, most mod structures): placed pieces are kept",
                        "as a box list instead of one ever more complex shape. Same structures, much faster.",
                        "Toggle in game: /kestrel structures on|off")
                .define("fastLayouts", true);
        STRUCTURE_PIECE_CHECKS = b.comment("Safety limit: piece checks per structure layout before Kestrel finishes it early",
                        "(stops broken structure pools from taking minutes). Deterministic: same seed, same result.",
                        "Normal structures need far fewer. 0 = no limit.")
                .defineInRange("maxPieceChecks", 100000, 0, Integer.MAX_VALUE);
        STRUCTURE_UPGRADE_CACHE = b.comment("Many mods ship structure files from old Minecraft versions that are upgraded block by block",
                        "on every load. Kestrel keeps the upgraded copy in .kestrel/cache/structures (safe to delete).")
                .define("upgradeCache", true);
        KEEP_TEMPLATES = b.comment("Keep loaded structure templates for the session, like vanilla does, even if another mod",
                        "(ModernFix) lets memory pressure drop them, which makes them load again and again.",
                        "Costs memory; only worth it if the profile shows many 'reloads avoided'.")
                .define("keepTemplatesLoaded", false);
        HEIGHT_CACHE = b.comment("Remember terrain heights that structures ask for before the terrain exists (same answers, computed once).")
                .define("terrainHeightCache", true);
        b.pop();
        b.push("modFixes");
        FLAMINGO_SLOTS = b.comment("Reliquified Artifacts: look up the Helium Flamingo's slots once per tick instead of on every swim check.")
                .define("heliumFlamingoSlotsPerTick", true);
        RELICS_LOOKUP = b.comment("Relics: for mobs, gather relic stacks once per tick and answer every relic check of that tick",
                        "from that list (roller skate, leafy mantle, ... ask several times per mob per tick). Players are not cached.")
                .define("relicsLookupPerTick", true);
        DRACONIC_MOBS = b.comment("Draconic Evolution: skip the 10-tick armor attribute refresh for mobs without Draconic gear",
                        "or Draconic modifiers (it would change nothing). Players always run the original code.")
                .define("draconicMobRefreshSkip", true);
        UTILITARIAN_POI = b.comment("Utilitarian: the sound muffler search (every sound) skips chunks that aren't loaded instead of",
                        "reading them from disk on the server thread. Those chunks are far from every player.")
                .define("utilitarianMufflerLoadedChunksOnly", true);
        TF_SPAWN_CACHE = b.comment("Twilight Forest: remember per chunk whether it has a TF landmark, so the spawn check (thousands of",
                        "times per second) doesn't look up the chunk's structures each time. Same spawns as before.")
                .define("twilightSpawnCache", true);
        XYCRAFT_IDLE = b.comment("XyCraft: its 27 machine systems run before and after every level tick in every dimension. Kestrel",
                        "skips the calls that can't do anything (empty hook, or no machines of that kind in the level).")
                .define("xycraftSkipIdleSystems", true);
        COSMETIC_ASYNC_SAVE = b.comment("Cosmetic Armor Reworked: write player files in the background instead of on the server thread",
                        "(each save forces a disk sync, ~100 ms on autosave). Pending writes finish before loading and on shutdown.")
                .define("cosmeticArmorBackgroundSave", true);
        AETHER_CAPE = b.comment("Aether: find the cape slot with a plain loop instead of a parallel stream. It runs for every",
                        "player model lookup (several times a frame) and woke the shared thread pool each time (~5% of the render thread).")
                .define("aetherCapeWithoutParallelStream", true);
        b.pop();
        b.push("factories");
        FACTORY_RANGE = b.comment("Machines farther than this many chunks from every player count as 'outside player range' (only",
                        "ticking because a chunk loader keeps them loaded). 0 = the server's simulation distance.",
                        "Used by the machine numbers in /kestrel profile and by /kestrel factories (measuring only, nothing is skipped).")
                .defineInRange("range", 0, 0, 64);
        b.pop();
        b.push("prediction");
        PREDICT = b.comment("Predictive chunk loading: for players moving fast (flying, elytra, riding), load the chunks that",
                        "will come into view a few seconds ahead. Those chunks only load (like border chunks); nothing in them",
                        "ticks until the player is really near, so the game runs the same, chunks are just ready sooner.")
                .define("predictChunks", true);
        FRAME_GUARD = b.comment("Singleplayer: when frames suddenly get much slower than usual, world generation and predictive",
                        "loading hold back for a moment so the game stays smooth; they catch up right after.")
                .define("frameGuard", true);
        SAVE_BUDGET = b.comment("Vanilla saves up to 20 changed chunks per tick early (before they unload). In big packs one chunk",
                        "can take several ms, which makes lag spikes. Kestrel limits that step to a time budget per tick;",
                        "the other chunks are saved a bit later (later tick, unload or autosave). Nothing is lost.")
                .define("budgetEarlyChunkSaves", true);
        EDGE_GUARD = b.comment("Water/lava next to a chunk that isn't ready yet retries a moment later, and comparator updates",
                        "don't load neighbouring chunks, instead of the server stopping until that chunk is ready.")
                .define("chunkEdgeGuard", true);
        SAVE_BUDGET_MS = b.comment("Time budget per tick for early chunk saves (ms).")
                .defineInRange("earlySaveBudgetMs", 3, 1, 50);
        PREDICT_SECONDS = b.comment("How many seconds ahead to look.")
                .defineInRange("secondsAhead", 4, 1, 10);
        PREDICT_MAX_PENDING = b.comment("At most this many predicted chunks waiting to load at once, so they never crowd out",
                        "the chunks a player needs right now.")
                .defineInRange("maxWaiting", 16, 1, 256);
        PREDICT_MIN_SPEED = b.comment("Only for players faster than this (blocks per tick; sprinting is about 0.28, flying 0.55).")
                .defineInRange("minSpeed", 0.35, 0.05, 10.0);
        b.pop();
        b.push("spikes");
        SPIKES = b.comment("Lag spike recorder: when a server tick runs long, Kestrel looks at what the server thread is doing",
                        "every few ms and keeps that for /kestrel spikes. Normal ticks cost nothing measurable.")
                .define("recordSpikes", true);
        SPIKE_MS = b.comment("A tick slower than this (ms) counts as a spike. Sampling starts at half of it.")
                .defineInRange("thresholdMs", 50, 10, 2000);
        SPIKE_SAMPLE_MS = b.comment("How often (ms) the server thread is sampled during a slow tick.")
                .defineInRange("sampleEveryMs", 2, 1, 50);
        b.pop();
        b.push("serverInfo");
        SERVER_INFO = b.comment("Players with Kestrel can see this server's CPU, cores, memory, TPS and settings in their",
                        "pause menu (Kestrel > Server info). Only memory/GC JVM flags are shared, never -D values or paths.")
                .define("shareWithPlayers", true);
        SERVER_INFO_OPS_ONLY = b.comment("Only show it to operators (permission level 2 or higher).")
                .define("operatorsOnly", false);
        b.pop();
        b.push("clientFixes");
        ARS_SKY = b.comment("Ars Nouveau draws the sky, clouds and rain a second time every frame for its sky blocks.",
                        "Kestrel only does that while a sky block is on screen. Looks the same, saves ~0.2 ms per frame.")
                .define("arsSkyOnlyWhenVisible", true);
        GOGGLE_FOG = b.comment("Reliquified Artifacts: check the night vision goggles once per tick, not on every fog event.")
                .define("reliquifiedGoggleFogPerTick", true);
        MAHOU_ENTITIES = b.comment("Mahou Tsukai: copy the entity list once per frame for its world renderers instead of four times.")
                .define("mahouEntityListPerFrame", true);
        MFFS_GLITCH = b.comment("MFFS: skip the full-screen projector glitch pass while nothing glitchy is on screen.")
                .define("mffsGlitchOnlyWhenUsed", true);
        KUBEJS_HIGHLIGHT = b.comment("KubeJS: skip its highlight buffer clears and full-screen depth copy every frame while nothing is",
                        "highlighted. Looks the same.")
                .define("kubejsHighlightOnlyWhenUsed", true);
        JEI_BACKGROUND = b.comment("EXPERIMENTAL: start JEI on a background thread after joining, so the game doesn't freeze for",
                        "the ~45 s JEI needs in ATM10. JEI appears when it's ready. If a mod's JEI plugin errors or JEI looks",
                        "wrong, turn this off again.")
                .define("jeiBackgroundStart", false);
        b.pop();
        SPEC = b.build();
    }

    /** False if Kestrel was switched off when the game started, so none of its hooks are in the game (until a restart). */
    public static boolean hooksActive() {
        return !"off".equals(System.getProperty("kestrel.hooks"));
    }

    /** The master switch, or true while the config isn't loaded yet. */
    public static boolean master() {
        try {
            return MASTER.get();
        } catch (IllegalStateException notLoaded) {
            return true;
        }
    }

    /** A feature switch combined with the master switch. */
    public static boolean on(ModConfigSpec.BooleanValue feature) {
        return MASTER.get() && feature.get();
    }
}
