# Kestrel

A mod loader for Minecraft 26.3 that runs NeoForge mods unchanged but can add them without
relaunching: client-only mods while you play, content mods from the title screen. Mods that
rewrite game classes (Mixins and similar) still need a restart.

Status: **milestone 1**, the loader-independent core and an inspection tool. It does not run
inside Minecraft yet. See [ARCHITECTURE.md](ARCHITECTURE.md) for the design, the hard limits
and the plan.

## Build and test

Needs a JDK 21 or newer (Minecraft 26.3 itself needs 25).

```sh
./gradlew test
```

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
