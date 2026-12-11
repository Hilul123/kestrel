package dev.kestrel.neoforge;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;

/**
 * Quick access: a "Kestrel settings" button on the title screen (the config editor) and a "Kestrel"
 * button in the pause menu (the Kestrel screen, same as Mods > Kestrel > Config). Both sit in the
 * top-left corner so they don't collide with other mods' buttons.
 */
final class MenuButtons {
    private MenuButtons() {}

    static void onInit(ScreenEvent.Init.Post event) {
        Screen screen = event.getScreen();
        if (screen instanceof TitleScreen) {
            event.addListener(Button.builder(Component.literal("Kestrel settings"), b -> screen.getMinecraft().setScreen(settings(screen)))
                    .bounds(4, 4, 100, 20)
                    .tooltip(Tooltip.create(Component.literal("Change Kestrel's options (config/kestrel-common.toml) in game")))
                    .build());
            event.addListener(restartButton(screen, 100));
        } else if (screen instanceof PauseScreen pause && pause.showsPauseMenu()) {
            event.addListener(Button.builder(Component.literal("Kestrel"), b -> screen.getMinecraft().setScreen(new KestrelScreen(screen)))
                    .bounds(4, 4, 70, 20)
                    .tooltip(Tooltip.create(Component.literal("Kestrel screen: hot-loaded mods, main-thread time, settings")))
                    .build());
            event.addListener(Button.builder(Component.literal("Server info"), b -> screen.getMinecraft().setScreen(new ServerInfoScreen(screen)))
                    .bounds(4, 28, 70, 20)
                    .tooltip(Tooltip.create(Component.literal("Server TPS, chunk speed and ping; CPU, cores, memory and settings if the server runs Kestrel")))
                    .build());
            event.addListener(restartButton(screen, 70));
        }
    }

    /** "Restart game" below the other Kestrel button(s); greyed out unless the game was started by Prism Launcher. */
    private static Button restartButton(Screen screen, int width) {
        int y = screen instanceof TitleScreen ? 28 : 52;
        boolean possible = RestartGame.plan() != null;
        Button b = Button.builder(Component.literal("Restart game"), btn -> screen.getMinecraft().setScreen(RestartGame.confirm(screen)))
                .bounds(4, y, width, 20)
                .tooltip(Tooltip.create(Component.literal(possible
                        ? "Save, close and start this instance again (e.g. after replacing a mod jar)"
                        : "Only works when the game was started by Prism Launcher")))
                .build();
        b.active = possible;
        return b;
    }

    /** NeoForge's config editor for Kestrel's options. */
    static Screen settings(Screen parent) {
        ModContainer mod = ModList.get().getModContainerById(KestrelCommon.MODID).orElseThrow();
        return new ConfigurationScreen(mod, parent);
    }
}
