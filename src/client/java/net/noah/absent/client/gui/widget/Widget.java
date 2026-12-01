package net.noah.absent.client.gui.widget;

import com.google.gson.JsonObject;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.Colors;
import net.noah.absent.client.gui.GuiUtil;


import java.util.List;

public abstract class Widget {

    protected int x, y, width, height;
    protected final String      name;
    protected final Category    category;
    protected String            subCategory;
    protected String            tooltip;
    private Supplier<Boolean>   visibilityCondition = null;
    private String              visibilityConditionId = null;
    private Supplier<String>    configKeySupplier = null;

    /** Timestamp (ms) when the mouse first entered this widget's label area. -1 = not hovering. */
    private long hoverStartMs = -1;
    private Runnable onChange;

    public Widget(String name, Category category) {
        this.name     = name;
        this.category = category;
    }

    // ─── Builder-style setters ─────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    public <T extends Widget> T tooltip(String text)    { this.tooltip = text; return (T) this; }
    @SuppressWarnings("unchecked")
    public <T extends Widget> T subCategory(String sub) { this.subCategory = sub; return (T) this; }
    @SuppressWarnings("unchecked")
    public <T extends Widget> T visibleWhen(String id, Supplier<Boolean> condition) { this.visibilityConditionId = id; this.visibilityCondition = condition; return (T) this; }
    @SuppressWarnings("unchecked")
    public <T extends Widget> T onChange(Runnable callback) { this.onChange = callback; return (T) this; }
    @SuppressWarnings("unchecked")
    public <T extends Widget> T configKey(Supplier<String> supplier) { this.configKeySupplier = supplier; return (T) this; }

    // ─── Bounds ───────────────────────────────────────────────────────────────

    public void setBounds(int x, int y, int width, int height) {
        this.x = x; this.y = y; this.width = width; this.height = height;
    }

    public int getHeight() { return 20; }

    public boolean blocksInput() { return false; }

    // ─── Layout helpers ───────────────────────────────────────────────────────

    protected int labelWidth() { return (int)(width * 0.45f); }
    protected int controlX()   { return x + labelWidth(); }
    protected int controlW()   { return width - labelWidth(); }

    // ─── Rendering helpers ────────────────────────────────────────────────────

    protected void fillRounded(GuiGraphicsExtractor g, int rx, int ry, int rw, int rh, int color, int r) {
        GuiUtil.fillRounded(g, rx, ry, rw, rh, color, r);
    }

    /** Standard widget row: surface fill, faint outline, violet outline on hover. */
    protected void renderRowBg(GuiGraphicsExtractor g, boolean hovered, int h) {
        GuiUtil.fillRoundedBordered(g, x, y, width, h,
                hovered ? Colors.ELEMENT_BG_HOVER : Colors.ELEMENT_BG,
                hovered ? Colors.BORDER_HOVER : Colors.CARD_BORDER, 4);
    }

    protected void renderLabel(GuiGraphicsExtractor g) {
        int ty = y + Minecraft.getInstance().font.lineHeight / 2 + 2;
        g.text(Minecraft.getInstance().font, name, x + 6, ty, Colors.TEXT_PRIMARY, false);
    }

    // ─── Hit-testing ──────────────────────────────────────────────────────────

    public boolean isHovered(double mouseX, double mouseY) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    public boolean isLabelHovered(int mouseX, int mouseY) {
        if (tooltip == null) return false;
        boolean over = mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
        if (!over) {
            hoverStartMs = -1;
            return false;
        }
        if (hoverStartMs == -1) hoverStartMs = System.currentTimeMillis();
        return System.currentTimeMillis() - hoverStartMs >= 750;
    }

    // ─── Abstract / overrideable rendering ────────────────────────────────────

    public abstract void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta);

    /** Called after all siblings have rendered so pop-ups appear on top. */
    public void renderPopup(GuiGraphicsExtractor g, int mouseX, int mouseY) {}

    public void renderTooltip(GuiGraphicsExtractor g, int mouseX, int mouseY, int maxWidth) {
        renderTooltip(g, mouseX, mouseY, maxWidth, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    /**
     * Renders the tooltip below the widget row, clipped to the panel bounds.
     *
     * @param panelX1  left edge of the scissor region
     * @param panelY1  top edge of the scissor region
     * @param panelX2  right edge of the scissor region
     * @param panelY2  bottom edge of the scissor region
     */
    public void renderTooltip(GuiGraphicsExtractor g, int mouseX, int mouseY, int maxWidth,
                              int panelX1, int panelY1, int panelX2, int panelY2) {
        if (tooltip == null) return;
        var font = Minecraft.getInstance().font;
        List<FormattedCharSequence> lines = font.split(Component.literal(tooltip), maxWidth - 10);
        if (lines.isEmpty()) return;

        int lineH = font.lineHeight + 2;
        int th    = lines.size() * lineH + 6;
        int tw    = 0;
        for (FormattedCharSequence line : lines) tw = Math.max(tw, font.width(line));
        tw += 10; // padding

        // Position below the widget row, left-aligned with it.
        int tx = x;
        int ty = y + height + 2;

        // Keep within panel bounds horizontally.
        if (tx + tw > panelX2) tx = panelX2 - tw;
        if (tx < panelX1)      tx = panelX1;

        // If it would overflow the bottom, flip above the widget instead.
        if (ty + th > panelY2) ty = y - th - 2;
        // Clamp to top of panel.
        if (ty < panelY1) ty = panelY1;

        g.enableScissor(panelX1, panelY1, panelX2, panelY2);
        GuiUtil.fillRoundedBordered(g, tx, ty, tw, th, Colors.TOOLTIP_BG, Colors.BORDER, 3);
        int lineY = ty + 3;
        for (FormattedCharSequence line : lines) {
            g.text(font, line, tx + 5, lineY, Colors.TEXT_PRIMARY, false);
            lineY += lineH;
        }
        g.disableScissor();
    }

    public boolean isConditionallyVisible() {
        return visibilityCondition == null || visibilityCondition.get();
    }

    public boolean hasVisibilityCondition() {
        return visibilityCondition != null;
    }

    // ─── Input events ─────────────────────────────────────────────────────────

    public void mouseClicked(MouseButtonEvent event, boolean bl) {}
    public void mouseReleased(MouseButtonEvent event) {}
    public void keyPressed(KeyEvent event) {}
    public void charTyped(CharacterEvent event) {}

    // ─── Config ───────────────────────────────────────────────────────────────

    protected String configKey() { return configKeySupplier != null ? configKeySupplier.get() : name; }

    public void saveToConfig(JsonObject json) {}
    public void loadFromConfig(JsonObject json) {}

    /** Revert this widget to the value it was constructed with. */
    public void resetToDefault() {}

    // ─── Accessors ────────────────────────────────────────────────────────────

    public String   getName()                   { return name; }
    public Category getCategory()               { return category; }
    public String   getSubCategory()            { return subCategory; }
    public String   getVisibilityConditionId()  { return visibilityConditionId; }
}