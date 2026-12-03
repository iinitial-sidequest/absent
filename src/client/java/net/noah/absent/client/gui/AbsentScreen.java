package net.noah.absent.client.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.noah.absent.client.ConfigManager;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.panel.CategoryPanel;
import net.noah.absent.client.gui.panel.ChooseMacroPanel;
import net.noah.absent.client.gui.panel.MacroPanel;
import net.noah.absent.client.gui.panel.SettingsPanel;
import net.noah.absent.client.macro.MacroManager;

import org.lwjgl.glfw.GLFW;

import static net.noah.absent.client.gui.GuiUtil.playClickSound;

/**
 * The Absent menu.  Layout mirrors the shard-tracker site:
 *   window (--panel) holding either
 *     Settings     : darkest sidebar of tabs (--data) + content area (--inset) holding surface-coloured cards
 *     Choose Macro : skill buttons + the macros of the selected skill
 *   and a footer bar with a status pill.
 *
 * The menu always opens on Settings. A small button in the top-right corner of the content area switches
 * pages: a play symbol on Settings (go to Choose Macro), a gear on Choose Macro (back to Settings).
 * Escape closes the whole menu from either page.
 */
public class AbsentScreen extends Screen {

    private static final int MACRO_PANEL_H = 24;
    private static final int MACRO_GAP     = 4;

    private enum Page { SETTINGS, CHOOSE_MACRO }

    /** Persists the selected category/subcategory across menu open/close. */
    private static Category lastCategory    = null;
    private static String   lastSubCategory = null;

    private Page page = Page.SETTINGS;

    private CategoryPanel    categoryPanel;
    private SettingsPanel    settingsPanel;
    private ChooseMacroPanel chooseMacroPanel;
    private MacroPanel       macroPanel;

    public AbsentScreen() {
        super(Component.literal("Absent Menu"));
    }

    @Override
    protected void init() {
        MacroManager.onMenuOpen();

        int guiX1  = this.width / 4;
        int guiY1  = this.height / 5;
        int guiX2  = (this.width / 4) * 3;
        int guiY2  = (this.height / 5) * 4;
        int catY1  = guiY1 + 6;
        // Reserve space at bottom for macro panel
        int catY2  = guiY2 - 6 - MACRO_PANEL_H - MACRO_GAP;
        int catX1  = guiX1 + 6;
        int catX2  = (this.width / 20) * 8;
        int setX1  = catX2 + 11;
        int setX2  = guiX2 - 6;
        int macroY = catY2 + MACRO_GAP;

        categoryPanel    = new CategoryPanel(catX1, catY1, catX2 - catX1, catY2 - catY1, lastCategory, lastSubCategory);
        settingsPanel    = new SettingsPanel(setX1, catY1, setX2 - setX1, catY2 - catY1,
                categoryPanel, guiX2 - guiX1);
        chooseMacroPanel = new ChooseMacroPanel(catX1, catY1, setX2 - catX1, catY2 - catY1);
        macroPanel       = new MacroPanel(catX1, macroY, setX2 - catX1, MACRO_PANEL_H);
    }

    @Override
    public void onClose() {
        lastCategory    = categoryPanel.getSelectedCategory();
        lastSubCategory = categoryPanel.getSelectedSubCategory();
        MacroManager.onMenuClose();
        ConfigManager.save();
        super.onClose();
    }

    // ─── Page switch button ───────────────────────────────────────────────────

    private static final int SWITCH_SIZE = 14;

    private int switchX() { return (this.width / 4) * 3 - 6 - SWITCH_SIZE - 3; }
    private int switchY() { return this.height / 5 + 6 + 2; }

    private boolean switchHit(double mx, double my) {
        return mx >= switchX() && mx < switchX() + SWITCH_SIZE && my >= switchY() && my < switchY() + SWITCH_SIZE;
    }

    private void renderSwitch(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        int bx = switchX(), by = switchY();
        boolean hov = switchHit(mouseX, mouseY);
        GuiUtil.fillRoundedBordered(g, bx, by, SWITCH_SIZE, SWITCH_SIZE,
                hov ? Colors.ACCENT_ACTIVE_BG_HOVER : Colors.SURFACE,
                hov ? Colors.ACCENT : Colors.BORDER_HOVER, 3);
        int color = hov ? Colors.ACCENT_ACTIVE_TEXT : Colors.ACCENT_SOFT;
        // Text symbols from Minecraft's font: play on Settings, gear on Choose Macro.
        String symbol = page == Page.SETTINGS ? "\u25B6" : "\u2699";
        g.text(font, symbol, bx + (SWITCH_SIZE - font.width(symbol)) / 2,
                by + (SWITCH_SIZE - font.lineHeight) / 2 + 1, color, false);
    }

    // ─── Rendering ────────────────────────────────────────────────────────────

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        // Apply any farm create/delete requested by last frame's clicks (they edit the
        // widget list, which can't happen while a click is being dispatched over it).
        net.noah.absent.client.gui.widget.WidgetManager.processPending();

        int guiX1 = this.width / 4;         int guiY1 = this.height / 5;
        int guiX2 = (this.width / 4) * 3;   int guiY2 = (this.height / 5) * 4;

        // Soft dim behind the window (the site's modal backdrop).
        g.fill(0, 0, this.width, this.height, 0x66000000);

        // Window: 6px --panel "frame" around the cards, like the site's modal border.
        GuiUtil.fillRoundedBordered(g, guiX1 - 1, guiY1 - 1, guiX2 - guiX1 + 2, guiY2 - guiY1 + 2,
                Colors.SCREEN_BG, Colors.CARD_BORDER, 6);

        int catX1  = guiX1 + 6;
        int catX2  = (this.width / 20) * 8;
        int catY1  = guiY1 + 6;
        int catY2  = guiY2 - 6 - MACRO_PANEL_H - MACRO_GAP;
        int setX1  = catX2 + 11;
        int setX2  = guiX2 - 6;
        int macroY = catY2 + MACRO_GAP;

        if (page == Page.SETTINGS) {
            // Sidebar is the darkest surface (--data); content + footer sit on --inset.
            innerFrame(g, catX1, catX2, catY1, catY2, Colors.DATA);
            innerFrame(g, setX1, setX2, catY1, catY2, Colors.PANEL_BG);
            categoryPanel.render(g, mouseX, mouseY, delta);
            settingsPanel.render(g, mouseX, mouseY, delta);
        } else {
            innerFrame(g, catX1, setX2, catY1, catY2, Colors.PANEL_BG);
            chooseMacroPanel.render(g, mouseX, mouseY, delta);
        }
        innerFrame(g, catX1, setX2, macroY, macroY + MACRO_PANEL_H, Colors.PANEL_BG);
        macroPanel.render(g, mouseX, mouseY, delta);
        renderSwitch(g, mouseX, mouseY);

        super.extractRenderState(g, mouseX, mouseY, delta);
    }

    // ─── Input ────────────────────────────────────────────────────────────────

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean bl) {
        if (event.button() == 0 && switchHit(event.x(), event.y())) {
            page = page == Page.SETTINGS ? Page.CHOOSE_MACRO : Page.SETTINGS;
            playClickSound();
            return true;
        }
        if (page == Page.SETTINGS) {
            categoryPanel.mouseClicked(event, bl);
            settingsPanel.mouseClicked(event, bl);
        } else {
            chooseMacroPanel.mouseClicked(event, bl);
        }
        return super.mouseClicked(event, bl);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        // Release goes to every panel so a scrollbar / slider drag can never get stuck after a page switch.
        categoryPanel.mouseReleased(event);
        settingsPanel.mouseReleased(event);
        chooseMacroPanel.mouseReleased(event);
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (page == Page.SETTINGS) {
            categoryPanel.mouseScrolled(mouseX, mouseY, scrollY);
            settingsPanel.mouseScrolled(mouseX, mouseY, scrollY);
        } else {
            chooseMacroPanel.mouseScrolled(mouseX, mouseY, scrollY);
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        // Escape leaves the menu entirely, whichever page is open (even while a field is being edited).
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (page == Page.SETTINGS) settingsPanel.keyPressed(event);
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (page == Page.SETTINGS) settingsPanel.charTyped(event);
        return super.charTyped(event);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    /** 1px rounded outline just outside a panel's bounds, with the given fill. */
    private void innerFrame(GuiGraphicsExtractor g, int x1, int x2, int y1, int y2, int fill) {
        GuiUtil.fillRoundedBordered(g, x1 - 1, y1 - 1, x2 - x1 + 2, y2 - y1 + 2,
                fill, Colors.BORDER_SOFT, 4);
    }
}