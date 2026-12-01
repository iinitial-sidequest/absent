package net.noah.absent.client.gui.panel;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.Colors;
import net.noah.absent.client.gui.GuiUtil;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static net.noah.absent.client.gui.Colors.CONNECTOR;
import static net.noah.absent.client.gui.GuiUtil.playClickSound;

/**
 * Sidebar of tabs, styled after the site's settings tabs: sits on the darkest
 * surface, tabs are transparent until hovered, and the active tab gets the
 * violet "tab on" fill + outline.  Categories that have sub-pages act as small
 * uppercase section headers.
 */
public class CategoryPanel extends Panel {

    // ─── Layout constants ─────────────────────────────────────────────────────
    private static final int PADDING     = 5;   // inset from panel edges
    private static final int TOP_OFFSET  = 5;   // gap from panel top to first row
    private static final int CAT_H       = 22;  // category header row height
    private static final int SUB_H       = 22;  // subcategory row height
    private static final int CAT_GAP     = 3;   // gap after a category header
    private static final int SUB_GAP     = 2;   // gap between subcategory rows
    private static final int SUB_INDENT  = 10;  // left indent for subcategory rows
    private static final int ACCENT_W    = 2;   // selected-subcategory accent bar width
    // ─── Scrollbar constants ──────────────────────────────────────────────────
    private static final int SB_W      = 3;   // scrollbar thumb width
    private static final int SB_MARGIN = 0;   // gap from panel right edge
    private static final int SCROLL_SPEED = 10;
    // ─── State ────────────────────────────────────────────────────────────────
    private Category            selectedCategory;
    private String              selectedSubCategory;
    private final Set<Category> expanded = new HashSet<>();
    private int                 scrollOffset = 0;

    // ─── Scrollbar drag state ─────────────────────────────────────────────────
    private boolean draggingScrollbar = false;
    private int     dragStartOffset   = 0;
    private double  dragStartMouseY   = 0;

    public CategoryPanel(int x, int y, int width, int height) {
        this(x, y, width, height, null, null);
    }

    public CategoryPanel(int x, int y, int width, int height, Category initialCategory, String initialSubCategory) {
        super(x, y, width, height);
        if (initialCategory != null) {
            selectedCategory    = initialCategory;
            selectedSubCategory = initialSubCategory;
            if (initialCategory.hasSubCategories()) expanded.add(initialCategory);
        } else {
            selectedCategory = Category.values()[0];
            if (selectedCategory.hasSubCategories()) {
                expanded.add(selectedCategory);
                selectedSubCategory = selectedCategory.getSubCategories()[0];
            }
        }
    }

    // ─── Content height ───────────────────────────────────────────────────────

    private int totalContentHeight() {
        int total = TOP_OFFSET;
        for (Category category : Category.values()) {
            total += CAT_H + CAT_GAP;
            if (category.hasSubCategories() && expanded.contains(category)) {
                total += category.getSubCategories().length * (SUB_H + SUB_GAP) + CAT_GAP;
            }
        }
        return total;
    }

    private int maxScroll() {
        return Math.max(0, totalContentHeight() - height);
    }

    private void clampScroll() {
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll()));
    }

    // ─── Rendering ────────────────────────────────────────────────────────────

    /** A tab: transparent at rest, surface on hover, violet when active. */
    private void drawTab(GuiGraphicsExtractor g, int tx, int ty, int tw, int th, boolean active, boolean hovered) {
        if (active) {
            GuiUtil.fillRoundedBordered(g, tx, ty, tw, th,
                    hovered ? Colors.ACCENT_ACTIVE_BG_HOVER : Colors.ACCENT_ACTIVE_BG, Colors.ACCENT, 3);
        } else if (hovered) {
            GuiUtil.fillRoundedBordered(g, tx, ty, tw, th, Colors.SURFACE, Colors.BORDER_HOVER, 3);
        }
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        clampScroll();
        fillRounded(g, x, y, width, height, Colors.DATA, 3);

        // Clip content to panel bounds
        g.enableScissor(x, y, x + width, y + height);

        int offsetY = y + TOP_OFFSET - scrollOffset;
        var font    = Minecraft.getInstance().font;

        for (Category category : Category.values()) {
            boolean hasSubs    = category.hasSubCategories();
            boolean isExpanded = expanded.contains(category);
            boolean isCurrent  = category == selectedCategory;

            // ── Category header ───────────────────────────────────────────────
            int rowX = x + PADDING;
            int rowW = width - PADDING * 2;

            boolean catHovered = mouseX >= rowX && mouseX < rowX + rowW && mouseY >= offsetY && mouseY < offsetY + CAT_H;
            int ty = offsetY + CAT_H / 2 - font.lineHeight / 2 + 1;

            if (hasSubs) {
                // Section header: no box, just an uppercase label + chevron (the site's .settings-title).
                if (catHovered) GuiUtil.fillRounded(g, rowX, offsetY, rowW, CAT_H, Colors.SURFACE, 3);
                String label = category.name().toUpperCase(Locale.ROOT);
                int labelColor = (isCurrent && isExpanded) ? Colors.ACCENT_TEXT
                        : catHovered ? Colors.TEXT_PRIMARY : Colors.TEXT_SECONDARY;
                g.text(font, label, rowX + 8, ty, labelColor, false);

                String arrow = isExpanded ? "▼" : "▶";
                int arrowColor = isExpanded ? Colors.SUB_ACCENT : Colors.TEXT_SUBCATEGORY;
                g.text(font, arrow, rowX + rowW - font.width(arrow) - 6, ty, arrowColor, false);
            } else {
                drawTab(g, rowX, offsetY, rowW, CAT_H, isCurrent, catHovered);
                int labelColor = isCurrent ? Colors.ACCENT_ACTIVE_TEXT
                        : catHovered ? Colors.TEXT_PRIMARY : Colors.TEXT_SECONDARY;
                g.text(font, category.name(), rowX + 8, ty, labelColor, false);
            }

            offsetY += CAT_H + CAT_GAP;

            // ── Subcategory rows ──────────────────────────────────────────────
            if (hasSubs && isExpanded) {
                String[] subs   = category.getSubCategories();
                int      subX   = rowX + SUB_INDENT;
                int      subW   = rowW - SUB_INDENT;

                for (int i = 0; i < subs.length; i++) {
                    String  sub         = subs[i];
                    boolean isSubSel    = isCurrent && sub.equals(selectedSubCategory);
                    boolean subHovered  = mouseX >= subX && mouseX < subX + subW && mouseY >= offsetY && mouseY < offsetY + SUB_H;

                    drawTab(g, subX, offsetY, subW, SUB_H, isSubSel, subHovered);

                    int subLabelColor = isSubSel ? Colors.ACCENT_ACTIVE_TEXT
                            : subHovered ? Colors.TEXT_PRIMARY : Colors.TEXT_SECONDARY;
                    int sty = offsetY + SUB_H / 2 - font.lineHeight / 2 + 1;
                    g.text(font, sub, subX + 8, sty, subLabelColor, false);

                    // Connector line:
                    int lineX = rowX + SUB_INDENT / 2;
                    if (i < subs.length - 1) {
                        g.fill(lineX, offsetY, lineX + 1, offsetY + SUB_H + SUB_GAP, CONNECTOR);
                        g.fill(lineX + 1, offsetY + SUB_H / 2, subX, offsetY + SUB_H / 2 + 1, CONNECTOR);
                    } else {
                        g.fill(lineX, offsetY, lineX + 1, offsetY + SUB_H / 2 + 1, CONNECTOR);
                        g.fill(lineX + 1, offsetY + SUB_H / 2, subX, offsetY + SUB_H / 2 + 1, CONNECTOR);
                    }

                    offsetY += SUB_H + SUB_GAP;
                }

                // Small breathing room after the last subcategory row
                offsetY += CAT_GAP;
            }
        }

        g.disableScissor();

        // ── Scrollbar ─────────────────────────────────────────────────────────
        int ms = maxScroll();
        if (ms > 0) {
            int sbX    = x + width - SB_MARGIN - SB_W;
            int trackY = y;
            int trackH = height;
            int thumbH = Math.max(16, (int)((float) height / totalContentHeight() * trackH));
            int thumbY = trackY + (ms > 0 ? (int)((float) scrollOffset / ms * (trackH - thumbH)) : 0);

            // Update scroll offset from active drag
            if (draggingScrollbar) {
                double dragRange = trackH - thumbH;
                if (dragRange > 0) {
                    double d = mouseY - dragStartMouseY;
                    scrollOffset = (int)(dragStartOffset + d / dragRange * ms);
                    clampScroll();
                    // Recompute thumbY with updated offset
                    thumbY = trackY + (int)((float) scrollOffset / ms * (trackH - thumbH));
                }
            }

            boolean thumbHov = (mouseX >= sbX - 2 && mouseX < sbX + SB_W + 2
                    && mouseY >= thumbY && mouseY < thumbY + thumbH) || draggingScrollbar;

            fillRounded(g, sbX, trackY, SB_W, trackH, Colors.SURFACE, 1);
            fillRounded(g, sbX, thumbY, SB_W, thumbH, thumbHov ? Colors.ACCENT_SOFT : Colors.ACCENT, 1);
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
        if (!isHovered(event.x(), event.y())) return;
        if (event.button() != 0) return;

        // ── Scrollbar thumb drag ──────────────────────────────────────────────
        int ms = maxScroll();
        if (ms > 0) {
            int sbX    = x + width - SB_MARGIN - SB_W;
            int trackY = y;
            int trackH = height;
            int thumbH = Math.max(16, (int)((float) height / totalContentHeight() * trackH));
            int thumbY = trackY + (int)((float) scrollOffset / ms * (trackH - thumbH));
            if (event.x() >= sbX - 2 && event.x() < sbX + SB_W + 2
                    && event.y() >= thumbY && event.y() < thumbY + thumbH) {
                draggingScrollbar = true;
                dragStartOffset   = scrollOffset;
                dragStartMouseY   = event.y();
                return;
            }
        }

        int offsetY = y + TOP_OFFSET - scrollOffset;

        for (Category category : Category.values()) {
            boolean hasSubs = category.hasSubCategories();
            int rowX = x + PADDING;
            int rowW = width - PADDING * 2;

            // ── Category header click ─────────────────────────────────────────
            if (event.x() >= rowX && event.x() <= rowX + rowW && event.y() >= offsetY && event.y() <= offsetY + CAT_H) {
                playClickSound();
                if (hasSubs) {
                    boolean wasExpanded = expanded.contains(category);
                    if (wasExpanded) {
                        // Collapse: if this was the selected category, keep it selected
                        // but clear subcategory (widgets won't show — that's intentional)
                        expanded.remove(category);
                    } else {
                        expanded.add(category);
                        selectedCategory    = category;
                        selectedSubCategory = category.getSubCategories()[0];
                    }
                } else {
                    selectedCategory    = category;
                    selectedSubCategory = null;
                }
                return;
            }
            offsetY += CAT_H + CAT_GAP;

            // ── Subcategory row clicks ────────────────────────────────────────
            if (hasSubs && expanded.contains(category)) {
                int subX = rowX + SUB_INDENT;
                int subW = rowW - SUB_INDENT;

                for (String sub : category.getSubCategories()) {
                    if (event.x() >= subX && event.x() <= subX + subW && event.y() >= offsetY && event.y() <= offsetY + SUB_H) {
                        playClickSound();
                        selectedCategory    = category;
                        selectedSubCategory = sub;
                        return;
                    }
                    offsetY += SUB_H + SUB_GAP;
                }
                offsetY += CAT_GAP;
            }
        }
    }

    // ─── Accessors ────────────────────────────────────────────────────────────

    public Category getSelectedCategory()    { return selectedCategory; }
    public String   getSelectedSubCategory() { return selectedSubCategory; }

    @Override
    public void mouseReleased(MouseButtonEvent event) {
        if (event.button() == 0) draggingScrollbar = false;
    }
}