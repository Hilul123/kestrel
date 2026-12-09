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
        try {
            dev.kestrel.neoforge.client.RenderFixes.arsSky = KestrelConfig.ARS_SKY.get();
            dev.kestrel.neoforge.client.RenderFixes.goggleFog = KestrelConfig.GOGGLE_FOG.get();
            dev.kestrel.neoforge.client.RenderFixes.mahouEntities = KestrelConfig.MAHOU_ENTITIES.get();
            dev.kestrel.neoforge.client.RenderFixes.mffsGlitch = KestrelConfig.MFFS_GLITCH.get();
        } catch (IllegalStateException notLoaded) {
            // keep defaults
        }
    }

    private static void registerCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("kestrel")
                .requires(Access::any)
                .then(SettingsGuard.configCommand())
                .then(SettingsGuard.accessCommand())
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

    /** Goes through {@link SettingsGuard}: role, limits, backup, automatic undo. */
    private static boolean guarded(CommandSourceStack source, String path, boolean on) {
        String error = SettingsGuard.change(source, path, String.valueOf(on));
        if (error == null) return true;
        source.sendFailure(Component.literal("Kestrel: " + error));
        return false;
    }
}
