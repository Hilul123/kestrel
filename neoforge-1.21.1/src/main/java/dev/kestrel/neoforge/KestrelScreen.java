package dev.kestrel.neoforge;

import dev.kestrel.core.pipeline.ModStatus;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Lists every jar Kestrel has seen since startup: what is running, what waits for the title
 * screen, what needs a restart and what failed, with the reason. Live mods can be switched off.
 * The list is refreshed from the pipeline once a second, never per frame.
 */
final class KestrelScreen extends Screen {
    private static final int ROW_HEIGHT = 36;

    private final @Nullable Screen parent;
    private StatusList list;
    private List<ModStatus> shown = List.of();
    private volatile List<ModStatus> latest;
    private int ticks;

    KestrelScreen(@Nullable Screen parent) {
        super(Component.translatable("kestrel.screen.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        list = new StatusList(minecraft, width, height - 88, 32);
        boolean on = dev.kestrel.neoforge.server.KestrelConfig.master();
        addRenderableWidget(Button.builder(Component.literal("Kestrel: " + (on ? "ON" : "OFF")), b -> {
                    setPower(!dev.kestrel.neoforge.server.KestrelConfig.master());
                    rebuildWidgets();
                })
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                        "Master switch for this computer. Off = every Kestrel fix, cache and hot-loading stops."
                        + " After a restart it doesn't hook into the game at all.")))
                .bounds(width / 2 - 102, height - 51, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Clean up..."), b -> minecraft.setScreen(new CleanupScreen(this)))
                .bounds(width / 2 + 2, height - 51, 100, 20).build());
        addRenderableWidget(list);
        addRenderableWidget(Button.builder(Component.literal("Main-thread time"), b -> minecraft.setScreen(new KestrelTimesScreen(this)))
                .bounds(width / 2 - 206, height - 27, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Server info"), b -> minecraft.setScreen(new ServerInfoScreen(this)))
                .bounds(width / 2 - 102, height - 27, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Settings"), b -> minecraft.setScreen(MenuButtons.settings(this)))
                .bounds(width / 2 + 2, height - 27, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(width / 2 + 106, height - 27, 100, 20).build());
        list.show(shown);
        refresh();
    }

    @Override
    public void tick() {
        if (++ticks % 20 == 0) refresh();
        List<ModStatus> next = latest;
        if (next != null && !next.equals(shown)) {
            shown = next;
            list.show(next);
        }
    }

    private void refresh() {
        KestrelClient client = KestrelClient.instance();
        if (client == null) return;
        client.pipeline().status().thenAccept(s -> latest = s);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 12, 0xFFFFFF);
        if (!dev.kestrel.neoforge.server.KestrelConfig.master()) {
            g.drawCenteredString(font, Component.literal("Kestrel is switched off. Nothing of it runs; turn it on below."),
                    width / 2, height / 2, 0xFFAA00);
        } else if (KestrelClient.instance() == null) {
            g.drawCenteredString(font, Component.literal("Kestrel is not running (it starts once the game has finished loading)."),
                    width / 2, height / 2, 0xFF5555);
        } else if (shown.isEmpty()) {
            g.drawCenteredString(font, Component.literal("Drop a mod jar into the mods folder and it shows up here."),
                    width / 2, height / 2, 0xAAAAAA);
        }
    }

    static void setPower(boolean on) {
        dev.kestrel.neoforge.server.KestrelConfig.MASTER.set(on);
        dev.kestrel.neoforge.server.KestrelConfig.MASTER.save();
        dev.kestrel.neoforge.server.ServerFixes.configChanged();
        if (on) {
            dev.kestrel.neoforge.server.Cleanup.cancel();
            KestrelClient.start(); // no-op if already running
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    private static Component stateLabel(ModStatus s) {
        return switch (s.state()) {
            case LOADED -> Component.literal("Loaded").withStyle(ChatFormatting.GREEN);
            case WAITING -> Component.literal("Waiting").withStyle(ChatFormatting.YELLOW);
            case NEXT_LAUNCH -> Component.literal("Next launch").withStyle(ChatFormatting.GOLD);
            case FAILED -> Component.literal("Failed").withStyle(ChatFormatting.RED);
        };
    }

    private final class StatusList extends ContainerObjectSelectionList<Row> {
        StatusList(Minecraft mc, int width, int height, int y) {
            super(mc, width, height, y, ROW_HEIGHT);
        }

        void show(List<ModStatus> statuses) {
            List<ModStatus> sorted = new ArrayList<>(statuses);
            sorted.sort(Comparator.comparing((ModStatus s) -> s.state().ordinal()).thenComparing(ModStatus::name));
            List<Row> rows = new ArrayList<>();
            for (ModStatus s : sorted) rows.add(new Row(s));
            replaceEntries(rows);
            setScrollAmount(getScrollAmount()); // the list can shrink; keep the scroll position inside it
        }

        @Override
        public int getRowWidth() {
            return Math.min(400, width - 20);
        }
    }

    private final class Row extends ContainerObjectSelectionList.Entry<Row> {
        private final ModStatus status;
        private final @Nullable Button unload;

        Row(ModStatus status) {
            this.status = status;
            this.unload = status.canUnload()
                    ? Button.builder(Component.literal("Switch off"), b -> switchOff()).size(70, 20).build()
                    : null;
        }

        private void switchOff() {
            KestrelClient client = KestrelClient.instance();
            if (client == null || unload == null) return;
            unload.active = false;
            client.pipeline().requestUnload(status.jar()).thenRun(KestrelScreen.this::refresh);
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int width, int height,
                           int mouseX, int mouseY, boolean hovering, float partialTick) {
            int textWidth = width - (unload != null ? 80 : 4);
            Component head = Component.literal(status.name()).withStyle(ChatFormatting.WHITE)
                    .append(Component.literal("  ")).append(stateLabel(status))
                    .append(Component.literal("  " + status.tier().name().toLowerCase().replace('_', ' ')).withStyle(ChatFormatting.DARK_GRAY));
            g.drawString(font, head, left + 2, top + 3, 0xFFFFFF);
            String detail = font.plainSubstrByWidth(status.detail(), textWidth);
            g.drawString(font, detail, left + 2, top + 15, 0xAAAAAA);
            String file = font.plainSubstrByWidth(status.jar().getFileName().toString(), textWidth);
            g.drawString(font, file, left + 2, top + 25, 0x666666);
            if (unload != null) {
                unload.setPosition(left + width - 74, top + 6);
                unload.render(g, mouseX, mouseY, partialTick);
            }
            if (hovering && mouseX < left + textWidth && font.width(status.detail()) > textWidth)
                g.renderTooltip(font, font.split(Component.literal(status.detail()), 250), mouseX, mouseY);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return unload == null ? List.of() : List.of(unload);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return unload == null ? List.of() : List.of(unload);
        }
    }
}
