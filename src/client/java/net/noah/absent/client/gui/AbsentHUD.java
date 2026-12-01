package net.noah.absent.client.gui;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.widget.*;
import net.noah.absent.client.macro.Farming;
import net.noah.absent.client.macro.MacroManager;

/**
 * Bottom-right HUD overlay showing:
 *   - Title card with the farm's name
 *   - Farm Setup (Pitch/Yaw, Speed from the farm's own setup) if the parent toggle and sub-toggle are on
 *   - Farming Stats (BpS, Timer) if the parent toggle and sub-toggle are on
 *
 * Widget references are resolved once at registration time and held directly,
 * so there is no per-frame widget list scanning.
 */
public class AbsentHUD {

    private static final Identifier ID = Identifier.fromNamespaceAndPath("absent", "farming_hud");

    private static final int PADDING  = 6;
    private static final int ROW_H    = 14;
    private static final int ROW_GAP  = 2;
    private static final int MIN_W    = 80;
    private static final int CORNER_R = 3;
    private static final int MARGIN   = 6;

    // Resolved once at register() time — no per-frame list scanning.
    private static ToggleWidget t_recommendedSettings;
    private static ToggleWidget t_pitchYaw;
    private static ToggleWidget t_speed;
    private static ToggleWidget t_farmingStats;
    private static ToggleWidget t_timer;

    public static void register() {
        // Resolve widget references now that WidgetManager.init() has run.
        for (var w : WidgetManager.WIDGETS) {
            if (!(w instanceof ToggleWidget tw)) continue;
            if (!Category.Farming.equals(w.getCategory())) continue;
            if (!"General".equals(w.getSubCategory())) continue;
            switch (w.getName()) {
                case "Farm Setup"       -> t_recommendedSettings = tw;
                case "Pitch/Yaw"            -> t_pitchYaw            = tw;
                case "Speed"                -> t_speed               = tw;
                case "Farming Stats"        -> t_farmingStats        = tw;
                case "Timer"                -> t_timer               = tw;
            }
        }

        HudElementRegistry.attachElementBefore(
                VanillaHudElements.CHAT,
                ID,
                AbsentHUD::render
        );
    }

    private static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        if (MacroManager.getSelectedMacro() == null) return;

        Farming farming = Farming.getActive();
        String macroName = farming != null ? farming.getFarmName() : MacroManager.getSelectedMacro();

        // ── Resolve which rows to show ────────────────────────────────────────
        boolean settingsOn = t_recommendedSettings != null && t_recommendedSettings.isEnabled();
        boolean showPitchYaw = settingsOn && t_pitchYaw != null && t_pitchYaw.isEnabled();
        boolean showSpeed    = settingsOn && t_speed    != null && t_speed.isEnabled();

        boolean statsOn   = t_farmingStats != null && t_farmingStats.isEnabled();
        boolean showTimer = statsOn && t_timer  != null && t_timer.isEnabled();

        // If no rows would be visible and both parent sections are off, hide the HUD entirely.
        boolean anyRowVisible = (showPitchYaw || showSpeed || showTimer) && farming != null;
        if (!anyRowVisible && !settingsOn && !statsOn) return;

        // ── Measure panel width ───────────────────────────────────────────────
        var font = mc.font;
        int panelW = Math.max(MIN_W, font.width(macroName) + PADDING * 2);

        if (showPitchYaw && farming != null)
            panelW = Math.max(panelW, font.width("Pitch/Yaw  " + pitchYawString(farming)) + PADDING * 2);
        if (showSpeed && farming != null)
            panelW = Math.max(panelW, font.width("Speed  " + speedString(farming)) + PADDING * 2);
        if (showTimer && farming != null)
            panelW = Math.max(panelW, font.width("Timer  --:--:--") + PADDING * 2);

        // ── Count content rows ────────────────────────────────────────────────
        int rows = 0;
        if (showPitchYaw && farming != null) rows++;
        if (showSpeed    && farming != null) rows++;
        if (showTimer    && farming != null) rows++;

        int titleH = ROW_H + 2;
        int panelH = PADDING + titleH + (rows > 0 ? PADDING / 2 + rows * (ROW_H + ROW_GAP) : 0);

        // ── Position bottom-right ─────────────────────────────────────────────
        int sx = mc.getWindow().getGuiScaledWidth()  - panelW - MARGIN;
        int sy = mc.getWindow().getGuiScaledHeight() - panelH - MARGIN;

        // ── Background ────────────────────────────────────────────────────────
        GuiUtil.fillRoundedBordered(g, sx, sy, panelW, panelH, Colors.PANEL_BG, Colors.BORDER, CORNER_R);

        // ── Title ─────────────────────────────────────────────────────────────
        int ty = sy + PADDING;
        g.text(font, macroName, sx + panelW / 2 - font.width(macroName) / 2, ty, Colors.TEXT_PRIMARY, false);

        int divY = ty + ROW_H;
        g.fill(sx + PADDING, divY, sx + panelW - PADDING, divY + 1, 0x22FFFFFF);

        // ── Content rows ──────────────────────────────────────────────────────
        int ry = divY + 1 + PADDING / 2 + ROW_GAP;

        if (showPitchYaw && farming != null)
            ry = drawRow(g, font, sx, ry, panelW, "Pitch/Yaw", pitchYawString(farming));
        if (showSpeed && farming != null)
            ry = drawRow(g, font, sx, ry, panelW, "Speed", speedString(farming));
        if (showTimer && farming != null)
            ry = drawRow(g, font, sx, ry, panelW, "Timer", timerString(farming));
    }

    // ── Row renderer ─────────────────────────────────────────────────────────

    private static int drawRow(GuiGraphicsExtractor g, net.minecraft.client.gui.Font font,
                               int sx, int ry, int panelW, String label, String value) {
        g.text(font, label, sx + PADDING, ry, Colors.TEXT_SECONDARY, false);
        g.text(font, value, sx + panelW - PADDING - font.width(value), ry, Colors.TEXT_PRIMARY, false);
        return ry + ROW_H + ROW_GAP;
    }

    // ── Value formatters ──────────────────────────────────────────────────────

    private static String pitchYawString(Farming farming) {
        return String.format("%.2f / %.2f", farming.getYaw(), farming.getPitch());
    }

    private static String speedString(Farming farming) {
        String s = farming.getSpeed();
        return s.isEmpty() ? "--" : s + "%";
    }

    private static String timerString(Farming farming) {
        long ms = farming.getElapsedMs();
        if (ms == 0) return "--:--:--";
        long s = (ms / 1000) % 60;
        long m = (ms / 60000) % 60;
        long h = ms / 3600000;
        return String.format("%02d:%02d:%02d", h, m, s);
    }
}