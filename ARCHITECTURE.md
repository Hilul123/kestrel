# Kestrel: architecture and feasibility

Kestrel (working name) is a mod loader for Minecraft that runs NeoForge mods unchanged but
loads them differently:

* client-only mods can be added (and removed) while you are in a world or on a server,
* other mods can be added from the title screen without relaunching,
* loading work happens on background threads, and what must touch the game thread is
  spread over many frames,
* you can still join normal NeoForge servers.

This document says how, and, just as importantly, where it cannot work.

## Target version

**First target: Minecraft 1.21.1, NeoForge 21.1.x, Java 21.** Most large NeoForge modpacks
(ATM10 and others) are on 1.21.1, so that is where Kestrel is useful first. Minecraft 26.x
(NeoForge 26.3, Java 25) follows as a second game bridge. The core module is
version-independent; only `classify/Signals` (NeoForge class names) and the in-game bridge
differ per version.

## The key decision: build on NeoForge, not beside it

"Running NeoForge mods" means more than reading `neoforge.mods.toml`. Mods call NeoForge's
APIs everywhere: the event buses, `DeferredRegister`, networking, capabilities, configs,
data maps, client rendering hooks. A loader that re-implemented all of that would be a
rewrite of NeoForge, and it would drift out of compatibility with every release.

So Kestrel is **NeoForge + FancyModLoader (FML) + a Kestrel layer**:

* Mods run against the real NeoForge, so they behave as they do today.
* The client speaks the real NeoForge network handshake, so joining NeoForge servers works.
* Kestrel only changes *when* and *how* mods get loaded.

The Kestrel layer is a loader extension plus a small companion mod with hooks into FML and
NeoForge internals. Some of what it needs is closed off in FML today (the mod list is
immutable after startup, mod containers are only created during startup, registries are
frozen). Milestone 2 will find out whether hooks are enough or whether we keep a small
patch set on top of FML (a fork rebased on each NeoForge release). We expect the patch set.

## Three load tiers

Every jar is classified by a static scan of its metadata and bytecode, without running it.

| Tier | When it can load | What qualifies |
|---|---|---|
| **LIVE** | Any time, including in a world or on a server. Can also be unloaded and upgraded in place. | Client-only (`@Mod(dist = CLIENT)` or `displayTest = IGNORE_ALL_VERSION/IGNORE_SERVER_VERSION`), no registry entries, no network payloads, only client events Kestrel can fire late (key mappings, GUI layers, client reload listeners), no Mixins/ATs/coremods. Typical: HUDs, zoom, keybind and screen tweaks. |
| **MAIN_MENU** | From the title screen, with no world open and no server connection. | Adds registry content (blocks, items, entities, data components), network payloads, capabilities, data maps, renderers/models that need a full resource reload, or anything not marked client-only. |
| **RESTART** | Next launch. Kestrel tells you, and the jar is picked up normally then. | Mixins, access transformers, coremods, loader services (language providers, locators), library jars on the boot layer, upgrading a mod that was loaded at startup. |

A mod is at least as strict as any new dependency it arrives with. The classifier is
deliberately conservative: a wrong LIVE verdict could crash a running game, a wrong
RESTART verdict only costs a relaunch.

## Hard limits

These are not bugs to fix later; they come from how the JVM, Minecraft and NeoForge work.

1. **Mixins, access transformers and coremods need a restart.** They rewrite classes as
   those classes are first loaded, and Minecraft's classes are loaded at startup. The JVM can
   redefine a loaded class, but not add fields or methods to it, and almost every Mixin does
   that (injector handlers are added methods). Many popular mods use Mixins (all the big
   performance mods, many quality-of-life mods), so in a typical modpack a large share of jars
   will be RESTART tier. `kestrel-inspect` shows the real share for a given mods folder.
2. **No new game content inside a world.** Registries are frozen after startup, their numeric
   IDs are synced to servers and written into saves, and the game caches them everywhere.
   Adding blocks or items while a world is running would corrupt that. At the title screen
   Kestrel can unfreeze, register the new mod's content, refreeze and rebuild caches, but this
   is the most fragile part of the project: some mods cache things in static fields at startup
   and will need compatibility fixes.
3. **Only LIVE mods can be unloaded.** Once a mod has put things into registries or worlds,
   removing it safely needs a restart.
4. **Startup mods can't see hot-loaded mods.** A hot-loaded jar sits in its own class loader on
   top of the game's. So a library that an already-running mod depends on can't be hot-loaded,
   and a mod that was loaded at startup can't be upgraded in place.
5. **Servers decide what must match.** Joining a server that needs mods you don't have still
   fails exactly like in NeoForge. Network channels are fixed for the life of a connection, so
   mods with network payloads are MAIN_MENU tier.
6. **We can't make unchanged mods multi-threaded.** Minecraft's game logic and rendering are
   single-threaded by design, and every mod's event handlers assume they run on the game thread.
   Moving them to other cores would cause random corruption. What Kestrel can do:
   * do all of its own work (scanning, class loading and verification, resource parsing) on
     background threads,
   * run what must touch the game in small time slices (2 ms per tick by default), so adding a
     mod never causes a long freeze,
   * keep NeoForge's existing parallel mod construction and setup,
   * later, show a per-mod main-thread time profile so you can see which mod costs frames.
   Performance mods that do restructure the game (chunk loading, rendering) are Mixin mods;
   they keep working, at RESTART tier.
7. **Classification is static.** A mod can do things by reflection that a bytecode scan can't
   see. Mitigations: conservative rules, a per-jar override list, and (M4) a crash guard that
   rolls back a failed live load and marks that jar RESTART from then on.

## Playing on NeoForge servers

The client is a real NeoForge client, so the login and configuration handshake is unchanged.
LIVE mods are client-only and register no channels or synced registries, so the server never
sees them. MAIN_MENU mods loaded from the title screen look to a server exactly as if they had
been there at launch. A later milestone can turn "server needs mods X and Y" into "load X and Y
from the title screen and reconnect", for mods that are MAIN_MENU tier.

## Threading model

```
mods folder ──poll 500 ms──▶ watcher ──▶ control thread (all decisions, single-threaded)
                                            │
                             worker pool ◀──┤ scan + classify jars, build class loader,
                       (cores − 3 threads)  │ define every class, parse resources
                                            │
                         game thread ◀──────┘ activation steps, ≤ 2 ms per tick
```

* **Control thread** owns the pipeline state: pending jars, active hot mods, messages.
* **Workers** do anything heavy that does not touch game state.
* **Game thread** runs `BudgetedTask` slices from `MainThreadBudgetExecutor.runSlice()`, called
  once per client tick by the NeoForge bridge. A task can yield and continue next tick.
* While a mod is being switched on or off, the bridge holds world joins and disconnects until
  `HotLoadPipeline.isBusy()` clears, so the state can't change under a MAIN_MENU load.

## What milestone 1 contains

`core/` is plain Java with no Minecraft dependency, so it builds and tests anywhere:

| Package | What it does |
|---|---|
| `metadata` | `ModJarScanner` reads `neoforge.mods.toml`, manifest, mixin configs, ATs, coremods, loader services, jar-in-jar metadata, and every type the bytecode references, plus `@Mod(dist=…)`. Uses the same libraries as FML (night-config, ASM). |
| `classify` | `HotLoadClassifier` gives the tier and the reasons. `Signals` is the one table of NeoForge class names to update when porting to a new version. |
| `deps` | `DependencyResolver` checks a batch of new jars against running mods with Maven version ranges (as FML does), ignores server-side dependencies, orders dependencies first, and propagates tiers and failures. |
| `load` | `HotModClassLoader`, one per hot jar, parent = game loader, peers = hot-loaded dependencies, unpacks jar-in-jar libraries, defines all classes on a worker. `LeakCheck` verifies an unloaded mod was garbage-collected. |
| `watch` | `ModsDirectoryWatcher` reports added, changed and removed jars once they stop changing. |
| `sched` | `MainThreadBudgetExecutor` (time-sliced game-thread work) and `WorkerPool`. |
| `pipeline` | `HotLoadPipeline` ties it together. `GameBridge` is the interface the NeoForge module implements. |
| `cli` | `kestrel-inspect <mods folder>` prints the tier and reasons for every jar. |

21 tests cover the scanner, classifier, resolver, scheduler, watcher, and the whole pipeline
against a fake game bridge (live load in world, waiting for the title screen, deferring to
restart, upgrade in place, unload, late-arriving dependency).

## Phased plan

| Milestone | Scope | Done when |
|---|---|---|
| **M1 (done)** | Core library, classifier, `kestrel-inspect`, tests. | `./gradlew test` passes; the inspect tool runs on a real mods folder. |
| **M2: live tier in game** | NeoForge 21.1 (Minecraft 1.21.1) dev environment (ModDevGradle, Java 21). Implement `GameBridge` for LIVE: create a mod container late, attach its mod event bus, construct the mod, fire client setup, key mapping, GUI layer and reload-listener events for that mod only, add its assets as a resource pack and reload them; reverse all of it on unload. Decide hooks vs FML patch set. | Drop a client-only HUD mod into `mods/` while in a world: it appears. Delete it: it's gone. Still able to join a NeoForge server. |
| **M3: title-screen tier** | Registry unfreeze and refreeze, `RegisterEvent` for the new mod, payload registration, full resource and data reload, cache rebuilds, hold world joins while busy. | Add a small content mod at the title screen, create a world, the new block exists. Join a server running the same mods. |
| **M4: usable product** | In-game Kestrel screen (loaded, waiting, next-launch and failed jars with reasons; switch live mods off), quick asset loading for small mods, per-mod main-thread time view, access-transformer research (below). Still to do: installer/launcher profile, per-jar overrides. | Someone else can install it and use it. |
| **M5: compatibility** | Run `kestrel-inspect` and live tests over popular 1.21.1 packs (e.g. ATM10), widen the late-fired event set, compatibility fixes for mods that cache at startup, server "load missing mods and reconnect" helper. | Published compatibility numbers. |
| **M6: 26.x** | Second game bridge for Minecraft 26.x / NeoForge 26.3 (Java 25). | Same M2/M3 checks pass on 26.x. |
| Later | Optional: reload MAIN_MENU-style mods on a dedicated server with no players online. | |

## Research: mods that need a restart only because of access transformers

In ATM10, 85 of 399 restart-only jars had no Mixins, coremods or loader services: only an
access transformer (AT). An AT edits the access flags of game classes as they first load, so it
can't apply to a game that is already running. But the AT only exists so the mod's *own* code
can reach something private; the mod's own code is still loaded late, so that side can change.

For each AT line, `kestrel-inspect` now looks at how the mod's classes use the target
(`core/.../at/AtRescueAnalyzer`) and sorts it into:

- **unused**: the code never touches it (common: copied AT templates, or for compat code paths);
- **covered**: another installed mod's AT already opens the same member, so it is open in the
  running game anyway (NeoForge's own AT opens many more, so the offline count is a lower bound);
- **rewrite**: the mod only reads or writes a field or calls a method or constructor. When Kestrel
  defines the hot class it can replace that instruction with an `invokedynamic` whose bootstrap
  gets a `MethodHandle` through `MethodHandles.privateLookupIn` (Minecraft's packages are open in
  NeoForge's module layer, which Kestrel's own reflection already relies on). After the first
  call the JIT treats it like a direct access, so there is no lasting cost;
- **hard**: the mod extends a class, overrides a method or calls a `super(...)` constructor that
  only the AT opens, or writes a static final field. That needs the game class itself changed,
  so these mods keep needing a restart.

A mod is rescuable when none of its lines are hard. At load time Kestrel would also check each
target in the running game first (by reflection), since everything already public needs no
rewrite at all. Next step: run the new report on ATM10 for real numbers, then implement the
rewrite in `HotModClassLoader` for the "rewrite" cases if the numbers justify it.
