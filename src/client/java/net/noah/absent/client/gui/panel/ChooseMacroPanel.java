package net.noah.absent.client.gui.panel;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.noah.absent.client.gui.Colors;
import net.noah.absent.client.gui.GuiUtil;
import net.noah.absent.client.macro.MacroManager;
import net.noah.absent.client.macro.MacroRegistry;
import net.noah.absent.client.macro.MacroRegistry.Skill;

import java.util.List;
import java.util.Locale;

import static net.noah.absent.client.gui.GuiUtil.playClickSound;

/**
 * The "Choose Macro" page. Left: one button per registered skill (they appear on their own, see
 * {@link MacroRegistry}). Right: that skill's macros as buttons: all of your farms under Farming,
 * the mining macros under Mining, and so on. Click a macro to select it, click it again to deselect.
 */
public class ChooseMacroPanel extends Panel {

    private static final int LEFT_W  = 100;
    private static final int GAP     = 6;
    private static final int PAD     = 5;
    private static final int ROW_H   = 22;
    private static final int ROW_GAP = 3;
    private static final int HEADER_H = 17;
    private static final int SB_W = 3;
    private static final int SCROLL_SPEED = 10;

    private int selectedSkill = 0;
    private int scrollOffset  = 0;

    public ChooseMacroPanel(int x, int y, int width, int height) {
        super(x, y, width, height);
    }

    // ─── Geometry ─────────────────────────────────────────────────────────────

    private int rightX() { return x + LEFT_W + GAP; }
    private int rightW() { return width - LEFT_W - GAP; }
    private int listTop() { return y + HEADER_H + PAD; }
    private int listH()   { return height - HEADER_H - PAD; }

    private Skill currentSkill() {
        List<Skill> skills = MacroRegistry.skills();
        if (skills.isEmpty()) return null;
        selectedSkill = Math.max(0, Math.min(selectedSkill, skills.size() - 1));
        return skills.get(selectedSkill);
    }

    private int contentH(Skill skill) {
        int n = skill == null ? 0 : skill.macros().size();
        return PAD + n * (ROW_H + ROW_GAP);
    }

    private int maxScroll(Skill skill) { return Math.max(0, contentH(skill) - listH()); }

    private static boolean in(double mx, double my, int rx, int ry, int rw, int rh) {
        return mx >= rx && mx < rx + rw && my >= ry && my < ry + rh;
    }

    // ─── Rendering ────────────────────────────────────────────────────────────

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        var font = Minecraft.getInstance().font;
        List<Skill> skills = MacroRegistry.skills();
        Skill skill = currentSkill();
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll(skill)));
        String selected = MacroManager.getSelectedMacro();

        fillRounded(g, x, y, width, height, Colors.PANEL_BG, 3);

        // ── Left column: skills ───────────────────────────────────────────────
        fillRounded(g, x, y, LEFT_W, height, Colors.DATA, 3);
        int ty = y + PAD;
        for (int i = 0; i < skills.size(); i++) {
            Skill s = skills.get(i);
            int rx = x + PAD, rw = LEFT_W - PAD * 2;
            boolean active = i == selectedSkill;
            boolean hov = in(mouseX, mouseY, rx, ty, rw, ROW_H);
            if (active) {
                GuiUtil.fillRoundedBordered(g, rx, ty, rw, ROW_H,
                        hov ? Colors.ACCENT_ACTIVE_BG_HOVER : Colors.ACCENT_ACTIVE_BG, Colors.ACCENT, 3);
            } else if (hov) {
                GuiUtil.fillRoundedBordered(g, rx, ty, rw, ROW_H, Colors.SURFACE, Colors.BORDER_HOVER, 3);
            }
            int labelColor = active ? Colors.ACCENT_ACTIVE_TEXT : hov ? Colors.TEXT_PRIMARY : Colors.TEXT_SECONDARY;
            int textY = ty + ROW_H / 2 - font.lineHeight / 2 + 1;
            g.text(font, s.name, rx + 8, textY, labelColor, false);

            // a dot when the running selection belongs to this skill
            if (selected != null && s.macros().contains(selected))
                g.fill(rx + rw - 8, ty + ROW_H / 2 - 2, rx + rw - 4, ty + ROW_H / 2 + 2, Colors.SUCCESS);
            ty += ROW_H + ROW_GAP;
        }
        if (skills.isEmpty())
            g.text(font, "No skills", x + 10, y + 10, Colors.TEXT_SECONDARY, false);

        // ── Right column: title strip ─────────────────────────────────────────
        int rx0 = rightX(), rw0 = rightW();
        String title = skill == null ? "" : skill.name.toUpperCase(Locale.ROOT);
        g.text(font, title, rx0 + 4, y + (HEADER_H - font.lineHeight) / 2 + 1, Colors.TEXT_SUBCATEGORY, false);
        g.fill(rx0, y + HEADER_H - 1, x + width - PAD, y + HEADER_H, Colors.BORDER_SOFT);
        if (skill == null) return;

        // ── Right column: macros ──────────────────────────────────────────────
        List<String> macros = skill.macros();
        if (macros.isEmpty()) {
            List<FormattedCharSequence> lines = font.split(Component.literal(skill.emptyHint), rw0 - 12);
            int ly = listTop() + 2;
            for (FormattedCharSequence line : lines) {
                g.text(font, line, rx0 + 6, ly, Colors.TEXT_SECONDARY, false);
                ly += font.lineHeight + 2;
            }
            return;
        }

        g.enableScissor(rx0, listTop(), x + width, y + height);
        int ry = listTop() - scrollOffset;
        int rowW = rw0 - PAD - (maxScroll(skill) > 0 ? SB_W + 3 : 0);
        for (String macro : macros) {
            boolean isSel = macro.equals(selected);
            boolean hov = in(mouseX, mouseY, rx0, ry, rowW, ROW_H) && mouseY >= listTop() && mouseY < y + height;
            int fill = isSel ? (hov ? Colors.ACCENT_ACTIVE_BG_HOVER : Colors.ACCENT_ACTIVE_BG)
                    : (hov ? Colors.ELEMENT_BG_HOVER : Colors.ELEMENT_BG);
            int border = isSel ? Colors.ACCENT : (hov ? Colors.BORDER_HOVER : Colors.CARD_BORDER);
            GuiUtil.fillRoundedBordered(g, rx0, ry, rowW, ROW_H, fill, border, 4);

            int textY = ry + ROW_H / 2 - font.lineHeight / 2 + 1;
            g.text(font, macro, rx0 + 8, textY, isSel ? Colors.ACCENT_ACTIVE_TEXT : Colors.TEXT_PRIMARY, false);

            if (isSel) {
                String tag = "Selected";
                int tagW = font.width(tag) + 14;
                int tx = rx0 + rowW - tagW - 4;
                int tint = (Colors.SUCCESS & 0x00FFFFFF) | 0x26000000;
                fillRounded(g, tx, ry + 4, tagW, ROW_H - 8, tint, 3);
                g.fill(tx + 4, ry + ROW_H / 2 - 2, tx + 8, ry + ROW_H / 2 + 2, Colors.SUCCESS);
                g.text(font, tag, tx + 10, textY, Colors.SUCCESS, false);
            }
            ry += ROW_H + ROW_GAP;
        }
        g.disableScissor();

        // ── Scrollbar ─────────────────────────────────────────────────────────
        int ms = maxScroll(skill);
        if (ms > 0) {
            int sbX = x + width - SB_W;
            int trackY = listTop(), trackH = listH();
            int thumbH = Math.max(16, (int) ((float) listH() / contentH(skill) * trackH));
            int thumbY = trackY + (int) ((float) scrollOffset / ms * (trackH - thumbH));
            fillRounded(g, sbX, trackY, SB_W, trackH, Colors.SURFACE, 1);
            fillRounded(g, sbX, thumbY, SB_W, thumbH, Colors.ACCENT, 1);
        }
    }

    // ─── Input ────────────────────────────────────────────────────────────────

    @Override
    public void mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!isHovered(mouseX, mouseY)) return;
        scrollOffset -= (int) (delta * SCROLL_SPEED);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll(currentSkill())));
    }

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean bl) {
        if (event.button() != 0 || !isHovered(event.x(), event.y())) return;
        double mx = event.x(), my = event.y();

        // Skill buttons
        List<Skill> skills = MacroRegistry.skills();
        int ty = y + PAD;
        for (int i = 0; i < skills.size(); i++) {
            if (in(mx, my, x + PAD, ty, LEFT_W - PAD * 2, ROW_H)) {
                if (i != selectedSkill) { selectedSkill = i; scrollOffset = 0; }
                playClickSound();
                return;
            }
            ty += ROW_H + ROW_GAP;
        }

        // Macro buttons
        Skill skill = currentSkill();
        if (skill == null || my < listTop()) return;
        int ry = listTop() - scrollOffset;
        int rowW = rightW() - PAD - (maxScroll(skill) > 0 ? SB_W + 3 : 0);
        String selected = MacroManager.getSelectedMacro();
        for (String macro : skill.macros()) {
            if (in(mx, my, rightX(), ry, rowW, ROW_H)) {
                playClickSound();
                if (macro.equals(selected)) MacroManager.deselect();   // click the selected macro again to deselect
                else skill.select(macro);
                return;
            }
            ry += ROW_H + ROW_GAP;
        }
    }
}