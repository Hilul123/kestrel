package dev.kestrel.neoforge;

import dev.kestrel.core.profile.FlameExport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/** One mod's listeners from the last measurement: own time per listener and event. */
final class KestrelListenersScreen extends Screen {
    private final Screen parent;
    private final String modId;

    KestrelListenersScreen(Screen parent, String modId, String displayName) {
        super(Component.literal(displayName + ": time per listener"));
        this.parent = parent;
        this.modId = modId;
    }

    @Override
    protected void init() {
        ListenerList list = new ListenerList(minecraft, width, height - 74, 32);
        addRenderableWidget(list);
        double seconds = Math.max(1e-3, Profiler.sessionNanos() / 1e9);
        List<FlameExport.Listener> mine = Profiler.tree() == null ? List.of()
                : FlameExport.listeners(Profiler.tree()).stream().filter(l -> l.mod().equals(modId)).toList();
        double max = mine.isEmpty() ? 1 : Math.max(1e-6, mine.get(0).selfNanos() / 1e6 / seconds);
        list.replace(mine.stream().map(l -> new Row(l, seconds, max)).toList());
        addRenderableWidget(Button.builder(Component.literal("Back"), b -> onClose())
                .bounds(width / 2 - 75, height - 27, 150, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        g.drawCenteredString(font, Component.literal("Own time (without events fired from inside), ms per second of play"),
                width / 2, 20, 0x888888);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    /** "ClientEvents.renderWorldLast" from "com.example.client.ClientEvents.renderWorldLast". */
    static String shortName(String label) {
        String main = label, tail = "";
        int space = label.indexOf(' ');
        if (space >= 0) {
            main = label.substring(0, space);
            tail = label.substring(space);
        }
        int last = main.lastIndexOf('.');
        int cut = tail.isEmpty() && last > 0 ? main.lastIndexOf('.', last - 1) : last;
        return main.substring(cut + 1) + tail;
    }

    private final class ListenerList extends ObjectSelectionList<Row> {
        ListenerList(Minecraft mc, int width, int height, int y) {
            super(mc, width, height, y, 24);
        }

        void replace(List<Row> rows) {
            replaceEntries(rows);
        }

        @Override
        public int getRowWidth() {
            return Math.min(420, width - 20);
        }
    }

    private final class Row extends ObjectSelectionList.Entry<Row> {
        private final FlameExport.Listener l;
        private final double ms, max, calls, perCall;

        Row(FlameExport.Listener l, double seconds, double max) {
            this.l = l;
            this.ms = l.selfNanos() / 1e6 / seconds;
            this.max = max;
            this.calls = l.calls() / seconds;
            this.perCall = l.calls() == 0 ? 0 : l.totalNanos() / 1e3 / l.calls();
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int width, int height,
                           int mouseX, int mouseY, boolean hovering, float partialTick) {
            int bar = (int) Math.round((width - 4) * Math.min(1, ms / max));
            g.fill(left, top, left + bar, top + height - 3, 0x40FFAA00);
            String value = String.format(Locale.ROOT, "%.2f ms/s", ms);
            g.drawString(font, font.plainSubstrByWidth(shortName(l.listener()), width - font.width(value) - 12), left + 2, top + 1, 0xFFFFFF);
            g.drawString(font, value, left + width - font.width(value) - 2, top + 1, 0xCCCCCC);
            String sub = String.format(Locale.ROOT, "%s  ·  %.0f calls/s  ·  %.1f µs each", l.event(), calls, perCall);
            g.drawString(font, font.plainSubstrByWidth(sub, width - 6), left + 2, top + 11, 0x999999);
            if (hovering) setTooltipForNextRenderPass(Component.literal(l.listener()));
        }

        @Override
        public Component getNarration() {
            return Component.literal(l.listener() + " " + String.format(Locale.ROOT, "%.2f", ms) + " milliseconds per second");
        }
    }
}
