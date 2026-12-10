package dev.kestrel.neoforge;

import dev.kestrel.neoforge.client.ClientServerHealth;
import dev.kestrel.neoforge.net.ServerInfoPayloads;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Pause menu > Kestrel > Server info. The top part is measured by this client and works on any
 * server; the rest comes from the server and only appears when the server runs Kestrel too.
 * "Copy" puts everything on the clipboard as plain text.
 */
final class ServerInfoScreen extends Screen {
    private static final int LINE = 11;

    private final @Nullable Screen parent;
    private List<String[]> rows = List.of();
    private double scroll;
    private int ticks;

    ServerInfoScreen(@Nullable Screen parent) {
        super(Component.literal("Server info"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.literal("Copy as text"), b -> minecraft.keyboardHandler.setClipboard(asText()))
                .bounds(width / 2 - 104, height - 27, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(width / 2 + 4, height - 27, 100, 20).build());
        request();
        rows = build();
    }

    private boolean serverHasKestrel() {
        ClientPacketListener c = minecraft.getConnection();
        return c != null && c.hasChannel(ServerInfoPayloads.Request.TYPE);
    }

    private void request() {
        if (serverHasKestrel()) PacketDistributor.sendToServer(ServerInfoPayloads.Request.INSTANCE);
    }

    @Override
    public void tick() {
        if (++ticks % 20 == 0) request();
        if (ticks % 5 == 0) rows = build();
    }

    /** Rows of {section} (header) or {label, value}. */
    private List<String[]> build() {
        List<String[]> out = new ArrayList<>();
        ClientPacketListener c = minecraft.getConnection();
        out.add(new String[]{"Measured from your side (works on any server)"});
        double tps10 = ClientServerHealth.tps(10), tps60 = ClientServerHealth.tps(60);
        out.add(new String[]{"Server TPS (10 s / 1 min)", Double.isNaN(tps10) ? "measuring..."
                : String.format("%.1f / %s", tps10, Double.isNaN(tps60) ? "..." : String.format("%.1f", tps60))});
        double since = ClientServerHealth.secondsSinceUpdate();
        if (!Double.isNaN(since))
            out.add(new String[]{"Last server time update", String.format("%.1f s ago%s", since, since > 3 ? " (server is stalling)" : "")});
        out.add(new String[]{"Chunks arriving (5 s / 30 s)", String.format("%.1f/s / %.1f/s",
                ClientServerHealth.chunksPerSecond(5), ClientServerHealth.chunksPerSecond(30))});
        if (c != null) {
            PlayerInfo me = minecraft.player == null ? null : c.getPlayerInfo(minecraft.player.getUUID());
            if (me != null) out.add(new String[]{"Ping (tab list)", me.getLatency() + " ms"});
            Integer view = field(c, "serverChunkRadius"), sim = field(c, "serverSimulationDistance");
            if (view != null) out.add(new String[]{"Server view distance", view + " chunks"});
            if (sim != null) out.add(new String[]{"Server simulation distance", sim + " chunks"});
            if (c.serverBrand() != null) out.add(new String[]{"Server software", c.serverBrand()});
            out.add(new String[]{"Players online", String.valueOf(c.getOnlinePlayers().size())});
        }
        out.add(new String[]{"Your client: memory used / max", mib(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory())
                + " / " + mib(Runtime.getRuntime().maxMemory()) + ", " + minecraft.getFps() + " fps"});

        if (!serverHasKestrel()) {
            out.add(new String[]{"From the server"});
            out.add(new String[]{"", "This server doesn't run Kestrel. If the owner adds it (server side, one jar),"});
            out.add(new String[]{"", "its CPU, cores, memory, TPS and settings show up here."});
            return out;
        }
        List<String> lines = ServerInfoPayloads.latest;
        if (lines.isEmpty()) {
            out.add(new String[]{"From the server"});
            out.add(new String[]{"", "waiting for the server..."});
            return out;
        }
        String section = null;
        for (String line : lines) {
            String[] p = line.split("\t", 3);
            if (p.length < 3) continue;
            if (!p[0].equals(section)) {
                section = p[0];
                out.add(new String[]{section});
            }
            out.add(new String[]{p[1], p[2]});
        }
        double age = (System.nanoTime() - ServerInfoPayloads.latestAtNanos) / 1e9;
        if (age > 5) out.add(new String[]{"", String.format("(server answer is %.0f s old; the server may be busy)", age)});
        return out;
    }

    private static @Nullable Integer field(Object o, String name) {
        try {
            return Reflect.get(ClientPacketListener.class, o, name);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String asText() {
        StringBuilder sb = new StringBuilder();
        for (String[] r : rows) {
            if (r.length == 1) sb.append('\n').append("== ").append(r[0]).append(" ==\n");
            else if (r[0].isEmpty()) sb.append(r[1]).append('\n');
            else sb.append(r[0]).append(": ").append(r[1]).append('\n');
        }
        return sb.toString().strip() + "\n";
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scroll = Math.max(0, Math.min(maxScroll(), scroll - scrollY * LINE * 3));
        return true;
    }

    private int maxScroll() {
        int h = 8;
        for (String[] r : rows) h += r.length == 1 ? LINE + 4 : LINE;
        return Math.max(0, h - (height - 64));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 12, 0xFFFFFF);
        int top = 30, bottom = height - 34;
        int left = Math.max(10, width / 2 - 210), valueX = left + 175;
        scroll = Math.min(scroll, maxScroll());
        g.enableScissor(0, top, width, bottom);
        int y = top + 2 - (int) scroll;
        String tooltip = null;
        for (String[] r : rows) {
            if (y > bottom) break;
            if (y + LINE >= top) {
                if (r.length == 1) {
                    g.drawString(font, Component.literal(r[0]).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), left, y + 2, 0xFFFFFF);
                } else if (r[0].isEmpty()) {
                    g.drawString(font, r[1], left + 8, y, 0xAAAAAA);
                } else {
                    g.drawString(font, font.plainSubstrByWidth(r[0], valueX - left - 12), left + 8, y, 0xAAAAAA);
                    String value = font.plainSubstrByWidth(r[1], width - valueX - 8);
                    g.drawString(font, value, valueX, y, 0xFFFFFF);
                    if (!value.equals(r[1]) && mouseY >= y && mouseY < y + LINE && mouseY >= top && mouseY < bottom && mouseX >= valueX)
                        tooltip = r[1];
                }
            }
            y += r.length == 1 ? LINE + 4 : LINE;
        }
        g.disableScissor();
        if (tooltip != null) g.renderTooltip(font, font.split(Component.literal(tooltip), 300), mouseX, mouseY);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    private static String mib(long bytes) {
        return (bytes >> 20) + " MiB";
    }
}
