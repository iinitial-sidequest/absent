package net.noah.absent.client.gui.widget;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.Colors;

import static net.noah.absent.client.gui.GuiUtil.playClickSound;

public class ButtonWidget extends Widget {

    /**
     * Controls how wide the button is within the working area.
     * <ul>
     *   <li>{@code FILL}    — stretches edge-to-edge (full working-area width).</li>
     *   <li>{@code DYNAMIC} — only as wide as the label text plus padding.</li>
     * </ul>
     */
    public enum FillMode { FILL, DYNAMIC }

    /**
     * Horizontal position of the button within the working area
     * (only meaningful when {@link FillMode#DYNAMIC} is used).
     */
    public enum Alignment { LEFT, CENTER, RIGHT }

    private final Runnable  onClick;
    private final int       preferredHeight;
    private final FillMode  fillMode;
    private final Alignment alignment;

    /**
     * @param name            Button label text.
     * @param category        Panel category — determines which settings panel renders this button.
     * @param height          Row height in pixels.
     * @param fillMode        Width behaviour: {@link FillMode#FILL} or {@link FillMode#DYNAMIC}.
     * @param alignment       Horizontal alignment when {@code fillMode} is {@code DYNAMIC}.
     * @param onClick         Action executed on left-click.
     */
    public ButtonWidget(String name, Category category, int height, FillMode fillMode, Alignment alignment, Runnable onClick) {
        super(name, category);
        this.preferredHeight = height;
        this.fillMode        = fillMode;
        this.alignment       = alignment;
        this.onClick         = onClick;
    }

    @Override
    public int getHeight() { return preferredHeight; }

    // ─── Internal geometry ────────────────────────────────────────────────────

    private int buttonWidth() {
        return fillMode == FillMode.FILL
                ? width
                : Math.min(width, Minecraft.getInstance().font.width(name) + 20);
    }

    private int buttonX() {
        int bw = buttonWidth();
        return switch (alignment) {
            case LEFT   -> x;
            case CENTER -> x + (width - bw) / 2;
            case RIGHT  -> x + width - bw;
        };
    }

    private boolean isButtonHovered(double mouseX, double mouseY) {
        int bw = buttonWidth();
        int bx = buttonX();
        return mouseX >= bx && mouseX < bx + bw && mouseY >= y && mouseY < y + preferredHeight;
    }

    // ─── Rendering / input ────────────────────────────────────────────────────

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        int bw = buttonWidth();
        int bx = buttonX();
        fillRounded(g, bx, y, bw, preferredHeight,
                isButtonHovered(mouseX, mouseY) ? Colors.ACCENT_HOVER : Colors.ACCENT, 4);
        var font = Minecraft.getInstance().font;
        int tx = bx + bw / 2 - font.width(name) / 2;
        int ty = y + 1 + preferredHeight / 2 - font.lineHeight / 2;
        g.text(font, name, tx, ty, 0xFFFFFFFF, false);
    }

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean bl) {
        if (event.button() == 0 && isButtonHovered(event.x(), event.y())) {
            onClick.run();
            playClickSound();
        }
    }

    @Override
    public boolean isLabelHovered(int mouseX, int mouseY) {
        if (tooltip == null) return false;
        if (!isButtonHovered(mouseX, mouseY)) {
            return false;
        }
        // Reuse the parent's hover-delay timer logic
        return super.isLabelHovered(mouseX, mouseY);
    }

    /**
     * Positions the tooltip aligned to the button's actual rendered position
     * rather than the widget row's left edge, so CENTER/RIGHT buttons look correct.
     */
    @Override
    public void renderTooltip(GuiGraphicsExtractor g, int mouseX, int mouseY, int maxWidth,
                              int panelX1, int panelY1, int panelX2, int panelY2) {
        if (tooltip == null) return;
        var font = Minecraft.getInstance().font;
        var lines = font.split(net.minecraft.network.chat.Component.literal(tooltip), maxWidth - 10);
        if (lines.isEmpty()) return;

        int lineH = font.lineHeight + 2;
        int th    = lines.size() * lineH + 6;
        int tw    = 0;
        for (var line : lines) tw = Math.max(tw, font.width(line));
        tw += 10;

        int bw = buttonWidth();
        int bx = buttonX();

        // Align tooltip to the button, respecting its alignment.
        int tx = switch (alignment) {
            case LEFT   -> bx;
            case CENTER -> bx + bw / 2 - tw / 2;
            case RIGHT  -> bx + bw - tw;
        };

        int ty = y + preferredHeight + 2;

        // Clamp within panel bounds.
        if (tx + tw > panelX2) tx = panelX2 - tw;
        if (tx < panelX1)      tx = panelX1;
        if (ty + th > panelY2) ty = y - th - 2;
        if (ty < panelY1)      ty = panelY1;

        g.enableScissor(panelX1, panelY1, panelX2, panelY2);
        net.noah.absent.client.gui.GuiUtil.fillRoundedBordered(g, tx, ty, tw, th, Colors.TOOLTIP_BG, Colors.BORDER, 3);
        int lineY = ty + 3;
        for (var line : lines) {
            g.text(font, line, tx + 5, lineY, net.noah.absent.client.gui.Colors.TEXT_PRIMARY, false);
            lineY += lineH;
        }
        g.disableScissor();
    }
}