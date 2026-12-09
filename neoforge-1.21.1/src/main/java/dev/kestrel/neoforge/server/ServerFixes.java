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
    }

    public static void configChanged() {
        MobAi.reloadConfig();
    }

    private static void registerCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("kestrel")
                .requires(s -> s.hasPermission(2))
                .then(Commands.literal("ai")
                        .executes(ctx -> {
                            ctx.getSource().sendSuccess(() -> Component.literal("Kestrel far-mob AI throttle: "
                                    + (MobAi.enabled ? "on, from " + MobAi.distance + " blocks" : "off")), false);
                            return 1;
                        })
                        .then(Commands.literal("on").executes(ctx -> set(ctx.getSource(), true)))
                        .then(Commands.literal("off").executes(ctx -> set(ctx.getSource(), false)))));
    }

    private static int set(CommandSourceStack source, boolean on) {
        MobAi.setEnabled(on);
        source.sendSuccess(() -> Component.literal("Kestrel far-mob AI throttle " + (on ? "on" : "off")), true);
        return 1;
    }
}
