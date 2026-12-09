package dev.kestrel.neoforge;

import dev.kestrel.core.sched.RateTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

/** Game-thread time per mod, in milliseconds per second (1000 would be the whole thread). */
final class KestrelTimesScreen extends Screen {
    private static final int MEASURE_SECONDS = 60;

    private final @Nullable Screen parent;
    private final RateTracker rates = new RateTracker(0.3);
    private TimesList list;
    private Button measure;
    private int ticks;

    KestrelTimesScreen(@Nullable Screen parent) {
        super(Component.literal("Kestrel: main-thread time per mod"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        list = new TimesList(minecraft, width, height - 84, 32);
        addRenderableWidget(list);
        measure = addRenderableWidget(Button.builder(measureLabel(), b -> toggle())
                .bounds(width / 2 - 184, height - 27, 150, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Flamegraph (browser)"), b -> openFlamegraph())
                .bounds(width / 2 - 30, height - 27, 130, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), b -> onClose())
                .bounds(width / 2 + 104, height - 27, 80, 20).build());
        rates.sample(Profiler.totals(), System.nanoTime());
        refreshList();
    }

    /** During and after a "measure all" session: averages over the session (kept after it ends). Otherwise live hot-mod rates. */
    private void refreshList() {
        if (!Profiler.hasSession()) {
            list.show(rates.rates());
            return;
        }
        Map<String, Double> peaks = new HashMap<>();
        for (RateTracker.Rate r : rates.rates()) peaks.put(r.key(), r.peakMsPerSecond());
        list.show(Profiler.sessionAverages().stream()
                .map(e -> new RateTracker.Rate(e.getKey(), e.getValue(), Math.max(e.getValue(), peaks.getOrDefault(e.getKey(), 0.0))))
                .toList());
    }

    private Component measureLabel() {
        return Profiler.measuringAll()
                ? Component.literal("Stop (" + Profiler.secondsLeft() + " s left)")
                : Component.literal("Measure all mods (" + MEASURE_SECONDS + " s)");
    }

    private void toggle() {
        if (Profiler.measuringAll()) {
            Profiler.stop();
        } else {
            try {
                Profiler.measureAll(MEASURE_SECONDS);
            } catch (RuntimeException e) {
                KestrelMod.LOG.error("Kestrel: couldn't start measuring", e);
            }
            rates.reset();
            rates.sample(Profiler.totals(), System.nanoTime());
        }
        refreshList();
    }

    /** Writes the report files (for the running session: what's measured so far) and opens the page. */
    private void openFlamegraph() {
        java.nio.file.Path p = Profiler.measuringAll() || Profiler.lastReport() == null ? Profiler.export() : Profiler.lastReport();
        if (p == null) {
            status = "Nothing measured yet: press Measure first.";
            return;
        }
        status = "Saved to " + net.neoforged.fml.loading.FMLPaths.GAMEDIR.get().relativize(p) + " (+ .txt and .folded.txt)";
        net.minecraft.Util.getPlatform().openFile(p.toFile());
    }

    private String status;

    @Override
    public void tick() {
        measure.setMessage(measureLabel());
        if (++ticks % 20 == 0) {
            rates.sample(Profiler.totals(), System.nanoTime());
            refreshList();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        g.drawCenteredString(font, Component.literal("Event listeners and HUD only; mixins and block/entity ticking are not counted."),
                width / 2, 20, 0x888888);
        String hint = Profiler.measuringAll() ? "Measuring every mod (" + Profiler.sessionSeconds() + " s so far). Close this screen and play; come back to see results."
                : Profiler.hasSession() ? "Average over the last measurement (" + Profiler.sessionSeconds() + " s). Press Measure to run it again."
                : "Hot-loaded mods are always measured. Press Measure to include every mod.";
        g.drawCenteredString(font, Component.literal(status != null ? status
                : Profiler.tree() != null ? hint + " Click a mod for its listeners." : hint), width / 2, height - 46, 0xAAAAAA);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    private final class TimesList extends ObjectSelectionList<Row> {
        TimesList(Minecraft mc, int width, int height, int y) {
            super(mc, width, height, y, 14);
        }

        void show(List<RateTracker.Rate> rs) {
            double max = rs.isEmpty() ? 1 : Math.max(0.05, rs.get(0).msPerSecond());
            replaceEntries(rs.stream().filter(r -> r.peakMsPerSecond() > 0).map(r -> new Row(r, max)).toList());
            setScrollAmount(getScrollAmount()); // the list can shrink; keep the scroll position inside it
        }

        @Override
        public int getRowWidth() {
            return Math.min(360, width - 20);
        }
    }

    private final class Row extends ObjectSelectionList.Entry<Row> {
        private final RateTracker.Rate rate;
        private final double max;
        private final String name;

        Row(RateTracker.Rate rate, double max) {
            this.rate = rate;
            this.max = max;
            this.name = Profiler.displayName(rate.key());
        }

        @Override
        public void render(GuiGraphics g, int index, int top, int left, int width, int height,
                           int mouseX, int mouseY, boolean hovering, float partialTick) {
            int barWidth = (int) Math.round((width - 4) * Math.min(1, rate.msPerSecond() / max));
            g.fill(left, top, left + barWidth, top + height - 2, 0x40FFAA00);
            g.drawString(font, font.plainSubstrByWidth(name, width - 130), left + 2, top + 2, 0xFFFFFF);
            String value = String.format(Locale.ROOT, "%.2f ms/s  (peak %.1f)", rate.msPerSecond(), rate.peakMsPerSecond());
            g.drawString(font, value, left + width - font.width(value) - 2, top + 2, 0xCCCCCC);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (Profiler.tree() != null) minecraft.setScreen(new KestrelListenersScreen(KestrelTimesScreen.this, rate.key(), name));
            return true;
        }

        @Override
        public Component getNarration() {
            return Component.literal(name + " " + String.format(Locale.ROOT, "%.2f", rate.msPerSecond()) + " milliseconds per second");
        }
    }
}
