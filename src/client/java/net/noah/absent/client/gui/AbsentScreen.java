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
import net.noah.absent.client.gui.panel.MacroPanel;
import net.noah.absent.client.gui.panel.SettingsPanel;
import net.noah.absent.client.macro.MacroManager;

/**
 * The Absent menu.  Layout mirrors the shard-tracker site:
 *   window (--panel) → darkest sidebar of tabs (--data) + content area (--inset)
 *   holding surface-coloured cards, and a footer bar with a status pill.
 */
public class AbsentScreen extends Screen {

    private static final int MACRO_PANEL_H = 24;
    private static final int MACRO_GAP     = 4;

    /** Persists the selected category/subcategory across menu open/close. */
    private static Category lastCategory    = null;
    private static String   lastSubCategory = null;

    private CategoryPanel categoryPanel;
    private SettingsPanel settingsPanel;
    private MacroPanel    macroPanel;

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
        int titleY = guiY1 + 5;
        int catY1  = titleY + 14;
        // Reserve space at bottom for macro panel
        int catY2  = guiY2 - 6 - MACRO_PANEL_H - MACRO_GAP;
        int catX1  = guiX1 + 6;
        int catX2  = (this.width / 20) * 8;
        int setX1  = catX2 + 11;
        int setX2  = guiX2 - 6;
        int macroY = catY2 + MACRO_GAP;

        categoryPanel = new CategoryPanel(catX1, catY1, catX2 - catX1, catY2 - catY1, lastCategory, lastSubCategory);
        settingsPanel = new SettingsPanel(setX1, catY1, setX2 - setX1, catY2 - catY1,
                categoryPanel, guiX2 - guiX1);
        macroPanel    = new MacroPanel(catX1, macroY, setX2 - catX1, MACRO_PANEL_H);
    }

    @Override
    public void onClose() {
        lastCategory    = categoryPanel.getSelectedCategory();
        lastSubCategory = categoryPanel.getSelectedSubCategory();
        MacroManager.onMenuClose();
        ConfigManager.save();
        super.onClose();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        // Apply any farm create/delete requested by last frame's clicks (they edit the
        // widget list, which can't happen while a click is being dispatched over it).
        net.noah.absent.client.gui.widget.WidgetManager.processPending();

        int guiX1 = this.width / 4;         int guiY1 = this.height / 5;
        int guiX2 = (this.width / 4) * 3;   int guiY2 = (this.height / 5) * 4;
        int centerX = this.width / 2;

        // Soft dim behind the window (the site's modal backdrop).
        g.fill(0, 0, this.width, this.height, 0x66000000);

        // Window: 6px --panel "frame" around the cards, like the site's modal border.
        GuiUtil.fillRoundedBordered(g, guiX1 - 1, guiY1 - 1, guiX2 - guiX1 + 2, guiY2 - guiY1 + 2,
                Colors.SCREEN_BG, Colors.CARD_BORDER, 6);

        // Header: violet wordmark, muted byline, hairline beneath (site-header).
        String title  = "§lAbsent";
        String byline = "  by Note";
        int    titleY = guiY1 + 5;
        int    titleX = centerX - (font.width(title) + font.width(byline)) / 2;
        g.text(font, title,  titleX, titleY, Colors.ACCENT_SOFT);
        g.text(font, byline, titleX + font.width(title), titleY, Colors.TEXT_SUBCATEGORY);
        g.fill(guiX1 + 6, titleY + 11, guiX2 - 6, titleY + 12, Colors.BORDER_SOFT);

        int catX1  = guiX1 + 6;
        int catX2  = (this.width / 20) * 8;
        int catY1  = titleY + 14;
        int catY2  = guiY2 - 6 - MACRO_PANEL_H - MACRO_GAP;
        int setX1  = catX2 + 11;
        int setX2  = guiX2 - 6;
        int macroY = catY2 + MACRO_GAP;

        // Sidebar is the darkest surface (--data); content + footer sit on --inset.
        innerFrame(g, catX1, catX2, catY1, catY2, Colors.DATA);
        innerFrame(g, setX1, setX2, catY1, catY2, Colors.PANEL_BG);
        innerFrame(g, catX1, setX2, macroY, macroY + MACRO_PANEL_H, Colors.PANEL_BG);

        categoryPanel.render(g, mouseX, mouseY, delta);
        settingsPanel.render(g, mouseX, mouseY, delta);
        macroPanel.render(g, mouseX, mouseY, delta);

        super.extractRenderState(g, mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean bl) {
        categoryPanel.mouseClicked(event, bl);
        settingsPanel.mouseClicked(event, bl);
        return super.mouseClicked(event, bl);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        categoryPanel.mouseReleased(event);
        settingsPanel.mouseReleased(event);
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        categoryPanel.mouseScrolled(mouseX, mouseY, scrollY);
        settingsPanel.mouseScrolled(mouseX, mouseY, scrollY);
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        settingsPanel.keyPressed(event);
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        settingsPanel.charTyped(event);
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