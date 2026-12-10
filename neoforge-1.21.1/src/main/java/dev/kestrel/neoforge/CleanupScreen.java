package dev.kestrel.neoforge;

import dev.kestrel.neoforge.server.Cleanup;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Kestrel screen > Clean up: lists Kestrel's files on this computer and deletes them when the game closes. */
final class CleanupScreen extends Screen {
    private final @Nullable Screen parent;
    private List<FormattedCharSequence> text = List.of();

    CleanupScreen(@Nullable Screen parent) {
        super(Component.literal("Remove Kestrel's files"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        String body = "Kestrel switches itself off now and deletes these files when you close the game:"
                + Cleanup.describe(Cleanup.Mode.DATA)
                + "\n\n\"Uninstall\" also deletes config/kestrel-common.toml; remove the Kestrel jar before the next start."
                + "\nThis only affects this computer, not a server you play on."
                + (Cleanup.scheduled() != null ? "\n\nAlready scheduled (" + Cleanup.scheduled().name().toLowerCase() + ")." : "");
        text = font.split(Component.literal(body), Math.min(400, width - 40));
        int y = height - 27;
        addRenderableWidget(Button.builder(Component.literal("Delete files, stay off"), b -> done(Cleanup.Mode.DATA))
                .bounds(width / 2 - 206, y, 132, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Uninstall (configs too)"), b -> done(Cleanup.Mode.UNINSTALL))
                .bounds(width / 2 - 66, y, 132, 20).build());
        addRenderableWidget(Button.builder(Component.literal(Cleanup.scheduled() != null ? "Keep Kestrel (undo)" : "Cancel"), b -> {
                    if (Cleanup.scheduled() != null) {
                        Cleanup.cancel();
                        KestrelScreen.setPower(true);
                    }
                    onClose();
                })
                .bounds(width / 2 + 74, y, 132, 20).build());
    }

    private void done(Cleanup.Mode mode) {
        Cleanup.schedule(mode);
        onClose();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 12, 0xFFFFFF);
        int y = 32;
        int left = width / 2 - Math.min(400, width - 40) / 2;
        for (FormattedCharSequence line : text) {
            g.drawString(font, line, left, y, 0xDDDDDD);
            y += 10;
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }
}
