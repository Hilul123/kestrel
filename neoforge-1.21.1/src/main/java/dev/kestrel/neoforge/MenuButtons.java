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
        } else if (screen instanceof PauseScreen pause && pause.showsPauseMenu()) {
            event.addListener(Button.builder(Component.literal("Kestrel"), b -> screen.getMinecraft().setScreen(new KestrelScreen(screen)))
                    .bounds(4, 4, 70, 20)
                    .tooltip(Tooltip.create(Component.literal("Kestrel screen: hot-loaded mods, main-thread time, settings")))
                    .build());
            event.addListener(Button.builder(Component.literal("Server info"), b -> screen.getMinecraft().setScreen(new ServerInfoScreen(screen)))
                    .bounds(4, 28, 70, 20)
                    .tooltip(Tooltip.create(Component.literal("Server TPS, chunk speed and ping; CPU, cores, memory and settings if the server runs Kestrel")))
                    .build());
        }
    }

    /** NeoForge's config editor for Kestrel's options. */
    static Screen settings(Screen parent) {
        ModContainer mod = ModList.get().getModContainerById(KestrelCommon.MODID).orElseThrow();
        return new ConfigurationScreen(mod, parent);
    }
}
