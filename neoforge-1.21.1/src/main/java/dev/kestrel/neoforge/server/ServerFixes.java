package dev.kestrel.neoforge.server;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** {@code /kestrel ai [on|off]}: switches for the server-side fixes; settings live in config/kestrel-common.toml. */
public final class ServerFixes {
    private ServerFixes() {}

    public static void register(IEventBus gameBus) {
        gameBus.addListener(RegisterCommandsEvent.class, e -> registerCommand(e.getDispatcher()));
        SettingsGuard.register(gameBus);
        Factories.register(gameBus);
        SpikeRecorder.register(gameBus);
        ChunkPrediction.register(gameBus);
        gameBus.addListener(net.neoforged.neoforge.event.server.ServerStoppedEvent.class, e -> {
            ModFixes.flushWrites();
            StructureCaches.clear();
        });
    }

    public static void configChanged() {
        MobAi.reloadConfig();
        ParallelWorldgen.reloadConfig();
        StructureLayouts.reloadConfig();
        StructureCaches.reloadConfig();
        ModFixes.reloadConfig();
        SpikeRecorder.reloadConfig();
        ChunkPrediction.reloadConfig();
        FrameGuard.reloadConfig();
        ChunkSaving.reloadConfig();
        ChunkEdges.reloadConfig();
        try {
            dev.kestrel.neoforge.client.RenderFixes.arsSky = KestrelConfig.on(KestrelConfig.ARS_SKY);
            dev.kestrel.neoforge.jei.JeiBackgroundStart.enabled = KestrelConfig.on(KestrelConfig.JEI_BACKGROUND);
            dev.kestrel.neoforge.client.RenderFixes.goggleFog = KestrelConfig.on(KestrelConfig.GOGGLE_FOG);
            dev.kestrel.neoforge.client.RenderFixes.mahouEntities = KestrelConfig.on(KestrelConfig.MAHOU_ENTITIES);
            dev.kestrel.neoforge.client.RenderFixes.mffsGlitch = KestrelConfig.on(KestrelConfig.MFFS_GLITCH);
            dev.kestrel.neoforge.client.RenderFixes.kubejsHighlightIdle = KestrelConfig.on(KestrelConfig.KUBEJS_HIGHLIGHT);
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }

    private static void registerCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("kestrel")
                .requires(Access::any)
                .then(SettingsGuard.configCommand())
                .then(SettingsGuard.accessCommand())
                .then(Commands.literal("factories").requires(Access::profiler)
                        .executes(ctx -> Factories.start(ctx.getSource(), 120))
                        .then(Commands.argument("seconds", com.mojang.brigadier.arguments.IntegerArgumentType.integer(20, 900))
                                .executes(ctx -> Factories.start(ctx.getSource(),
                                        com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "seconds"))))
                        .then(Commands.literal("stop").executes(ctx -> Factories.stop(ctx.getSource()))))
                .then(Commands.literal("power")
                        .executes(ctx -> {
                            ctx.getSource().sendSuccess(() -> Component.literal(powerStatus()), false);
                            return 1;
                        })
                        .then(Commands.literal("on").requires(Access::owner).executes(ctx -> power(ctx.getSource(), true)))
                        .then(Commands.literal("off").requires(Access::owner).executes(ctx -> power(ctx.getSource(), false))))
                .then(Commands.literal("cleanup").requires(Access::owner)
                        .executes(ctx -> cleanupInfo(ctx.getSource()))
                        .then(Commands.literal("confirm").executes(ctx -> cleanup(ctx.getSource(), Cleanup.Mode.DATA)))
                        .then(Commands.literal("uninstall")
                                .executes(ctx -> {
                                    ctx.getSource().sendSuccess(() -> Component.literal("Kestrel uninstall would delete:"
                                            + Cleanup.describe(Cleanup.Mode.UNINSTALL)
                                            + "\nConfirm with /kestrel cleanup uninstall confirm, then stop the server and remove the Kestrel jar."), false);
                                    return 1;
                                })
                                .then(Commands.literal("confirm").executes(ctx -> cleanup(ctx.getSource(), Cleanup.Mode.UNINSTALL)))))
                .then(Commands.literal("ai").requires(Access::admin)
                        .executes(ctx -> {
                            ctx.getSource().sendSuccess(() -> Component.literal("Kestrel far-mob AI throttle: "
                                    + (MobAi.enabled ? "on, from " + MobAi.distance + " blocks" : "off")), false);
                            return 1;
                        })
                        .then(Commands.literal("on").executes(ctx -> set(ctx.getSource(), true)))
                        .then(Commands.literal("off").executes(ctx -> set(ctx.getSource(), false))))
                .then(Commands.literal("worldgen").requires(Access::admin)
                        .executes(ctx -> {
                            ctx.getSource().sendSuccess(() -> Component.literal("Kestrel parallel world generation: "
                                    + (ParallelWorldgen.enabled ? "on" + (ParallelWorldgen.structureStarts ? "" : " (without structure starts)")
                                    + ", features " + (ParallelWorldgen.features ? "on" : "off") : "off")), false);
                            return 1;
                        })
                        .then(Commands.literal("features")
                                .then(Commands.literal("on").executes(ctx -> setFeatures(ctx.getSource(), true)))
                                .then(Commands.literal("off").executes(ctx -> setFeatures(ctx.getSource(), false))))
                        .then(Commands.literal("on").executes(ctx -> setWorldgen(ctx.getSource(), true)))
                        .then(Commands.literal("off").executes(ctx -> setWorldgen(ctx.getSource(), false))))
                .then(Commands.literal("structures").requires(Access::admin)
                        .executes(ctx -> {
                            ctx.getSource().sendSuccess(() -> Component.literal("Kestrel fast structure layouts: "
                                    + (StructureLayouts.enabled ? "on" : "off") + ", limit "
                                    + (StructureLayouts.maxChecks > 0 ? StructureLayouts.maxChecks + " piece checks per structure" : "off")), false);
                            return 1;
                        })
                        .then(Commands.literal("on").executes(ctx -> setStructures(ctx.getSource(), true)))
                        .then(Commands.literal("off").executes(ctx -> setStructures(ctx.getSource(), false)))));
    }

    private static int setWorldgen(CommandSourceStack source, boolean on) {
        if (!guarded(source, "worldgen.parallelSteps", on)) return 0;
        source.sendSuccess(() -> Component.literal("Kestrel parallel world generation " + (on ? "on" : "off")), true);
        return 1;
    }

    private static int setFeatures(CommandSourceStack source, boolean on) {
        if (!guarded(source, "worldgen.parallelFeatures", on)) return 0;
        source.sendSuccess(() -> Component.literal("Kestrel parallel features " + (on ? "on (experimental)" : "off")
                + (ParallelWorldgen.enabled ? "" : "; note: /kestrel worldgen is off, so this has no effect")), true);
        return 1;
    }

    private static int setStructures(CommandSourceStack source, boolean on) {
        if (!guarded(source, "structures.fastLayouts", on)) return 0;
        source.sendSuccess(() -> Component.literal("Kestrel fast structure layouts " + (on ? "on" : "off")
                + " (applies to structures generated from now on)"), true);
        return 1;
    }

    private static int set(CommandSourceStack source, boolean on) {
        if (!guarded(source, "mobAi.enabled", on)) return 0;
        source.sendSuccess(() -> Component.literal("Kestrel far-mob AI throttle " + (on ? "on" : "off")), true);
        return 1;
    }

    private static String powerStatus() {
        String s = "Kestrel is " + (KestrelConfig.master() ? "ON" : "OFF");
        if (KestrelConfig.master() && !KestrelConfig.hooksActive())
            s += " (but it was off when the server started: most fixes need a restart to hook in)";
        if (!KestrelConfig.master() && KestrelConfig.hooksActive())
            s += " (all fixes inactive; after a restart it won't even hook into the game)";
        if (Cleanup.scheduled() != null) s += ". Its files will be deleted when the server stops.";
        return s;
    }

    private static int power(CommandSourceStack source, boolean on) {
        if (on) Cleanup.cancel();
        String error = SettingsGuard.change(source, "general.enabled", String.valueOf(on));
        if (error != null && !error.contains("already")) {
            source.sendFailure(Component.literal("Kestrel: " + error));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(powerStatus()), true);
        return 1;
    }

    private static int cleanupInfo(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal("Kestrel cleanup switches Kestrel off now and deletes, when the server stops:"
                + Cleanup.describe(Cleanup.Mode.DATA)
                + "\nConfirm with /kestrel cleanup confirm. To remove Kestrel completely (configs too): /kestrel cleanup uninstall."
                + "\nUndo before the server stops: /kestrel power on."), false);
        return 1;
    }

    private static int cleanup(CommandSourceStack source, Cleanup.Mode mode) {
        Cleanup.schedule(mode);
        source.sendSuccess(() -> Component.literal("Kestrel is now OFF. Its files will be deleted when the server stops"
                + (mode == Cleanup.Mode.UNINSTALL ? ", configs included. Remove the Kestrel jar before the next start." : "; the config stays (switched off).")
                + " Changed your mind? /kestrel power on"), true);
        return 1;
    }

    /** Goes through {@link SettingsGuard}: role, limits, backup, automatic undo. */
    private static boolean guarded(CommandSourceStack source, String path, boolean on) {
        String error = SettingsGuard.change(source, path, String.valueOf(on));
        if (error == null) return true;
        source.sendFailure(Component.literal("Kestrel: " + error));
        return false;
    }
}
