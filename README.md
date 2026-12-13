# Kestrel

A mod loader for Minecraft 1.21.1 (26.x later) that runs NeoForge mods unchanged but can add them without
relaunching: client-only mods while you play, content mods from the title screen. Mods that
rewrite game classes (Mixins and similar) still need a restart.

Status: **milestone 4 (experimental)**. The NeoForge 1.21.1 mod live-loads client-only mods
while you play, and loads content mods (blocks, items, entities, network payloads) from the
title screen. An in-game Kestrel screen (Mods list > Kestrel > Config, or an unbound key under
Controls > Kestrel) shows what loaded, what's waiting and why, lets you switch live mods off,
and shows game-thread time per mod. Mods that use Mixins, access transformers or create new registries are still
picked up on the next launch. See [ARCHITECTURE.md](ARCHITECTURE.md) for the design, the hard limits and the plan.

## Try it in a 1.21.1 modpack (e.g. ATM10)

1. Download the `kestrel-neoforge-1.21.1` artifact from the latest successful run on the
   repository's **Actions** tab and unzip it.
2. Put `kestrel-neoforge-1.21.1-<version>.jar` in the instance's `mods` folder, then start the
   pack normally.
3. Join a world. Drop a client-only mod (one `kestrel-inspect` lists as `LIVE`) into the
   `mods` folder. Within a few seconds a toast says it loaded. Delete the jar to unload it.
4. For a content mod (`MAIN_MENU` in `kestrel-inspect`), go to the title screen first, then
   drop it in. After the resource reload, open or create a world and its blocks and items are
   there. Content mods can't be unloaded; removing one takes effect on the next launch.
5. Open the Kestrel screen to see every jar added this session and why it is waiting, and
   press **Main-thread time** to see which mods use the most game-thread time (press
   **Measure all mods** to include mods loaded at startup for 60 seconds).
6. If something goes wrong, `logs/latest.log` has every Kestrel message (search for `Kestrel`).

Keep a backup of the instance: this is an early build.

## Build and test

Needs a JDK 21 or newer.

```sh
./gradlew build                     # core + NeoForge mod (needs maven.neoforged.net)
./gradlew -Pkestrel.coreOnly test   # core only
```

The mod jar ends up in `neoforge-1.21.1/build/libs/`.

## See what Kestrel could hot-load in your mods folder

```sh
./gradlew installDist
core/build/install/kestrel-inspect/bin/kestrel-inspect /path/to/.minecraft/mods
```

On Windows use `kestrel-inspect.bat`. It only reads the jars; it never runs mod code. Output:

```
LIVE      client ZOOM  [zoom-1.0.0.jar]
MAIN_MENU        BLOCKS  [blocks-1.0.0.jar]
            - adds blocks
            - is not marked client-only, so it may have server-side behaviour
RESTART   client PERFMOD  [perfmod-1.0.0.jar]
            - uses Mixins (perfmod.mixins.json); they only apply as classes first load

3 jars: 1 live (in world), 1 from title screen, 1 need restart
```

## Layout

```
neoforge-1.21.1/  the in-game mod for Minecraft 1.21.1 (GameBridge implementation)
core/        loader-independent core (no Minecraft dependency)
  metadata/  jar + neoforge.mods.toml + bytecode scanning
  classify/  LIVE / MAIN_MENU / RESTART classification
  deps/      dependency resolution against running mods
  load/      per-mod class loaders, leak check
  watch/     mods folder watcher
  sched/     worker pool, time-sliced game-thread executor
  pipeline/  hot-load pipeline and the GameBridge interface
  cli/       kestrel-inspect
```

## Bundled Lithium

The Kestrel jar contains [Lithium](https://github.com/CaffeineMC/lithium) by CaffeineMC (LGPL-3.0),
unchanged, as a NeoForge jar-in-jar mod (`META-INF/jarjar/`). Lithium's own license file is inside
that jar; its source code is at https://github.com/CaffeineMC/lithium. If a newer Lithium jar is in
the mods folder, NeoForge loads that one instead. Kestrel's master switch does not turn Lithium off.
Build without Lithium: `./gradlew build -Pkestrel.bundleLithium=false` (CI also uploads a
`kestrel-neoforge-1.21.1-nolithium` artifact).
