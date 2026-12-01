package net.noah.absent.client.gui.panel;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.noah.absent.client.gui.Colors;
import net.noah.absent.client.macro.MacroManager;

/**
 * Footer bar: the selected macro on the left, a status pill on the right.
 * The pill mirrors the website's badges — a faint tint of its colour behind
 * coloured text, with a small status dot.
 */
public class MacroPanel extends Panel {

    private static final int PADDING = 8;
    private static final int PILL_H  = 14;

    public MacroPanel(int x, int y, int width, int height) {
        super(x, y, width, height);
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        fillRounded(g, x, y, width, height, Colors.PANEL_BG, 3);

        var font = Minecraft.getInstance().font;
        int midY = y + height / 2 - font.lineHeight / 2;

        // ── Selected macro (left) ─────────────────────────────────────────────
        String macroName = MacroManager.getSelectedMacro();
        String caption   = "MACRO";
        g.text(font, caption, x + PADDING, midY, Colors.TEXT_SUBCATEGORY, false);
        g.text(font, macroName != null ? macroName : "None",
                x + PADDING + font.width(caption) + 6, midY,
                macroName != null ? Colors.ACCENT_TEXT : Colors.TEXT_SECONDARY, false);

        // ── Status pill (right) ───────────────────────────────────────────────
        MacroManager.State state = MacroManager.getState();
        String label;
        int    color;
        switch (state) {
            case RUNNING -> { label = "Running"; color = Colors.SUCCESS; }
            case PAUSED  -> {
                label = MacroManager.isPausedByMenu() ? "Paused (Menu)" : "Paused";
                color = 0xFFFFAA44;
            }
            default      -> { label = "Stopped"; color = Colors.TEXT_SECONDARY; }
        }

        int pillW = font.width(label) + 22;
        int pillX = x + width - pillW - 5;
        int pillY = y + (height - PILL_H) / 2;
        int tint  = (color & 0x00FFFFFF) | 0x26000000;   // ~15% of the status colour

        fillRounded(g, pillX, pillY, pillW, PILL_H, tint, 4);
        g.fill(pillX + 7, pillY + PILL_H / 2 - 2, pillX + 11, pillY + PILL_H / 2 + 2, color);
        g.text(font, label, pillX + 15, pillY + (PILL_H - font.lineHeight) / 2 + 1, color, false);
    }
}