package net.noah.absent.client.gui.panel;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.Colors;
import net.noah.absent.client.gui.widget.Widget;
import net.noah.absent.client.gui.widget.WidgetManager;

import java.util.Locale;

import static net.noah.absent.client.gui.Colors.CONNECTOR;

/**
 * Content area.  Like the site's settings panel it opens with a small uppercase
 * muted title (category · page) over a hairline, then lists the widgets as cards.
 */
public class SettingsPanel extends Panel {

    // ─── Scrollbar constants ──────────────────────────────────────────────────
    private static final int SB_W         = 3;
    private static final int SB_MARGIN    = 0;
    private static final int SCROLL_SPEED = 10;

    private static final int WIDGET_INDENT = 10;
    /** Height of the title strip at the top of the panel. */
    private static final int HEADER_H      = 17;

    private final CategoryPanel categoryPanel;
    private final int           guiWidth;

    private int      scrollOffset      = 0;
    private Category lastCategory      = null;
    private String   lastSubCategory   = null;

    // ─── Scrollbar drag state ─────────────────────────────────────────────────
    private boolean draggingScrollbar   = false;
    /** scrollOffset at the moment the drag started. */
    private int     dragStartOffset     = 0;
    /** Mouse Y at the moment the drag started. */
    private double  dragStartMouseY     = 0;

    public SettingsPanel(int x, int y, int width, int height, CategoryPanel categoryPanel, int guiWidth) {
        super(x, y, width, height);
        this.categoryPanel = categoryPanel;
        this.guiWidth      = guiWidth;
    }

    // ─── Visibility predicate ─────────────────────────────────────────────────

    private boolean isVisible(Widget widget) {
        Category selected = categoryPanel.getSelectedCategory();
        if (widget.getCategory() != selected)   return false;
        if (!widget.isConditionallyVisible())   return false;

        if (selected.hasSubCategories()) {
            String activeSub = categoryPanel.getSelectedSubCategory();
            if (activeSub == null) return false;
            return activeSub.equals(widget.getSubCategory());
        }
        return true;
    }

    // ─── Content height ───────────────────────────────────────────────────────

    /** Height of the scrollable area (below the title strip). */
    private int viewH() { return height - HEADER_H; }

    private int totalContentHeight() {
        int total = 10; // top + bottom padding
        for (Widget widget : WidgetManager.WIDGETS) {
            if (!isVisible(widget)) continue;
            total += widget.getHeight() + 4;
        }
        return total;
    }

    private int maxScroll() {
        return Math.max(0, totalContentHeight() - viewH());
    }

    private void clampScroll() {
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll()));
    }

    // ─── Scrollbar geometry ───────────────────────────────────────────────────

    private int sbX()     { return x + width - SB_MARGIN - SB_W; }
    private int trackY()  { return y + HEADER_H + 2; }
    private int trackH()  { return viewH() - 4; }
    private int thumbH()  { return Math.max(16, (int)((float) viewH() / Math.max(1, totalContentHeight()) * trackH())); }
    private int thumbY()  {
        int ms = maxScroll();
        return trackY() + (ms > 0 ? (int)((float) scrollOffset / ms * (trackH() - thumbH())) : 0);
    }

    private boolean isThumbHovered(double mx, double my) {
        int ty = thumbY();
        return mx >= sbX() - 2 && mx < sbX() + SB_W + 2 && my >= ty && my < ty + thumbH();
    }

    // ─── Rendering ────────────────────────────────────────────────────────────

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        // Reset scroll when the user switches to a different page
        Category currentCat = categoryPanel.getSelectedCategory();
        String   currentSub = categoryPanel.getSelectedSubCategory();
        if (currentCat != lastCategory || !equals(currentSub, lastSubCategory)) {
            scrollOffset  = 0;
            lastCategory  = currentCat;
            lastSubCategory = currentSub;
            draggingScrollbar = false;
        }

        // Update scroll offset from active drag
        if (draggingScrollbar) {
            int ms = maxScroll();
            if (ms > 0) {
                int th = thumbH();
                double dragRange = trackH() - th;
                if (dragRange > 0) {
                    double delta2 = mouseY - dragStartMouseY;
                    scrollOffset = (int)(dragStartOffset + delta2 / dragRange * ms);
                }
            }
        }

        clampScroll();
        fillRounded(g, x, y, width, height, Colors.PANEL_BG, 3);

        // ── Title strip: "FARMING · SETUP" over a hairline ────────────────────
        var font = Minecraft.getInstance().font;
        String title = currentCat.name().toUpperCase(Locale.ROOT);
        if (currentSub != null) title += "  ·  " + currentSub.toUpperCase(Locale.ROOT);
        g.text(font, title, x + 8, y + (HEADER_H - font.lineHeight) / 2 + 1, Colors.TEXT_SUBCATEGORY, false);
        g.fill(x + 5, y + HEADER_H - 1, x + width - 5, y + HEADER_H, Colors.BORDER_SOFT);

        // Clip widget rendering to the scrollable area
        g.enableScissor(x, y + HEADER_H, x + width, y + height);

        int offsetY = y + HEADER_H + 5 - scrollOffset;
        Widget hoveredLabelWidget = null;

        String id = null;
        int prevHeight = 0;

        for (Widget widget : WidgetManager.WIDGETS) {
            if (!isVisible(widget)) continue;
            int wh = widget.getHeight();
            if (widget.hasVisibilityCondition()) {
                int lineX = x + 5 + WIDGET_INDENT / 2;
                int widgetX = x + 5 + WIDGET_INDENT;
                widget.setBounds(x + WIDGET_INDENT + 5, offsetY, width - WIDGET_INDENT - 10, wh);

                if (id == null) {
                    id = widget.getVisibilityConditionId();
                    g.fill(lineX, offsetY, lineX + 1, offsetY + wh / 2 + 1, CONNECTOR);
                    g.fill(lineX + 1, offsetY + wh / 2, widgetX, offsetY + wh / 2 + 1, CONNECTOR);
                    prevHeight = wh;
                } else if (id.equals(widget.getVisibilityConditionId())) {
                    g.fill(lineX, offsetY - 4 - prevHeight / 2 + 1, lineX + 1, offsetY + wh / 2 + 1, CONNECTOR);
                    g.fill(lineX + 1, offsetY + wh / 2, widgetX, offsetY + wh / 2 + 1, CONNECTOR);
                    prevHeight = wh;
                } else {
                    id = widget.getVisibilityConditionId();
                    g.fill(lineX, offsetY, lineX + 1, offsetY + wh / 2 + 1, CONNECTOR);
                    g.fill(lineX + 1, offsetY + wh / 2, widgetX, offsetY + wh / 2 + 1, CONNECTOR);
                    prevHeight = wh;
                }
            } else {
                widget.setBounds(x + 5, offsetY, width - 10, wh);
            }
            widget.render(g, mouseX, mouseY, delta);
            if (widget.isLabelHovered(mouseX, mouseY)) hoveredLabelWidget = widget;
            offsetY += wh + 4;
        }

        g.disableScissor();

        // Popups (e.g. dropdown lists) render outside the scissor so they can overflow.
        for (Widget widget : WidgetManager.WIDGETS) {
            if (isVisible(widget)) widget.renderPopup(g, mouseX, mouseY);
        }

        // Tooltip renders inside the scissor so it is clipped to the panel.
        if (hoveredLabelWidget != null)
            hoveredLabelWidget.renderTooltip(g, mouseX, mouseY, guiWidth / 3,
                    x, y + HEADER_H, x + width, y + height);

        // ── Scrollbar ─────────────────────────────────────────────────────────
        int ms = maxScroll();
        if (ms > 0) {
            boolean thumbHov = isThumbHovered(mouseX, mouseY) || draggingScrollbar;

            fillRounded(g, sbX(), trackY(), SB_W, trackH(), Colors.SURFACE, 1);
            fillRounded(g, sbX(), thumbY(), SB_W, thumbH(), thumbHov ? Colors.ACCENT_SOFT : Colors.ACCENT, 1);
        }
    }

    // ─── Input ────────────────────────────────────────────────────────────────

    @Override
    public void mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!isHovered(mouseX, mouseY)) return;
        scrollOffset -= (int)(delta * SCROLL_SPEED);
        clampScroll();
    }

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean bl) {
        if (event.button() == 0 && maxScroll() > 0 && isThumbHovered(event.x(), event.y())) {
            draggingScrollbar = true;
            dragStartOffset   = scrollOffset;
            dragStartMouseY   = event.y();
            return;
        }

        for (Widget widget : WidgetManager.WIDGETS) {
            if (isVisible(widget) && widget.blocksInput()) {
                widget.mouseClicked(event, bl);
                return;
            }
        }
        for (Widget widget : WidgetManager.WIDGETS) {
            if (isVisible(widget)) widget.mouseClicked(event, bl);
        }
    }

    @Override
    public void mouseReleased(MouseButtonEvent event) {
        if (event.button() == 0) draggingScrollbar = false;
        for (Widget widget : WidgetManager.WIDGETS) {
            if (isVisible(widget)) widget.mouseReleased(event);
        }
    }

    @Override
    public void keyPressed(KeyEvent event) {
        for (Widget widget : WidgetManager.WIDGETS) {
            if (isVisible(widget)) widget.keyPressed(event);
        }
    }

    @Override
    public void charTyped(CharacterEvent event) {
        for (Widget widget : WidgetManager.WIDGETS) {
            if (isVisible(widget)) widget.charTyped(event);
        }
    }

    // ─── Util ─────────────────────────────────────────────────────────────────

    private static boolean equals(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}