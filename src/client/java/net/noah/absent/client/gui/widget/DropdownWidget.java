package net.noah.absent.client.gui.widget;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.Colors;

import java.util.List;

import static net.noah.absent.client.gui.GuiUtil.playClickSound;

public class DropdownWidget extends Widget {

    private static final int    OPTION_H  = 16;
    private static final String ARROW_CLOSED = "▶";
    private static final String ARROW_OPEN   = "▼";

    private final List<String> options;
    private String  current;
    private final String defaultOption;
    private boolean isOpen = false;
    private Runnable onChange = null;

    public DropdownWidget(String name, Category category, List<String> options, String defaultOption) {
        super(name, category);
        this.options       = options;
        this.defaultOption = defaultOption;
        this.current       = defaultOption;
    }

    public String getCurrent() { return current; }

    public DropdownWidget onChange(Runnable callback) { this.onChange = callback; return this; }

    /** While the list is open every click is routed exclusively to this widget. */
    @Override
    public boolean blocksInput() { return isOpen; }

    // ─── Width helpers ────────────────────────────────────────────────────────

    /**
     * Width of the collapsed selector box — dynamic, based on the currently
     * selected value (matches the pattern used by other widgets).
     */
    private int boxW() {
        var font = Minecraft.getInstance().font;
        int textW = font.width(current) + font.width(ARROW_CLOSED) + 20;
        return Math.min(controlW(), Math.max(40, textW));
    }

    /**
     * Width of the open option list — based on the longest option string so
     * every entry is always fully visible.
     */
    private int listW() {
        var font = Minecraft.getInstance().font;
        int max = 40;
        for (String option : options) max = Math.max(max, font.width(option) + 16);
        return max;
    }

    // ─── Rendering ────────────────────────────────────────────────────────────

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        renderRowBg(g, isHovered(mouseX, mouseY), height);
        renderLabel(g);

        int bw = boxW();
        int bx = x + width - bw - 2;
        int by = y + 2;
        int bh = height - 4;

        boolean boxHovered = mouseX >= bx && mouseX < bx + bw && mouseY >= by && mouseY < by + bh;
        fillRounded(g, bx, by, bw, bh, boxHovered ? Colors.INPUT_BG_HOVER : Colors.INPUT_BG, 3);

        var font  = Minecraft.getInstance().font;
        String arrow      = isOpen ? ARROW_OPEN : ARROW_CLOSED;
        int    arrowColor = isOpen ? Colors.SUB_ACCENT : Colors.TEXT_SECONDARY;
        int ty = by + bh / 2 - font.lineHeight / 2;
        g.text(font, current, bx + 8, ty, Colors.TEXT_PRIMARY, false);
        g.text(font, arrow, bx + bw - font.width(arrow) - 4, ty, arrowColor, false);
    }

    /** Renders the drop-down list above all sibling widgets (called by SettingsPanel after the main pass). */
    @Override
    public void renderPopup(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (!isOpen) return;
        var font = Minecraft.getInstance().font;

        int lw     = listW();
        int lx     = x + width - lw - 2; // right-aligned with the widget
        int ly     = y + height + 2;
        int totalH = options.size() * OPTION_H + 4;

        net.noah.absent.client.gui.GuiUtil.fillRoundedBordered(g, lx, ly, lw, totalH, Colors.INPUT_BG, Colors.BORDER, 3);

        for (int i = 0; i < options.size(); i++) {
            int optY          = ly + 2 + i * OPTION_H;
            boolean optHovered  = mouseX >= lx && mouseX <= lx + lw && mouseY >= optY && mouseY <= optY + OPTION_H;
            boolean optSelected = options.get(i).equals(current);

            if (optSelected || optHovered)
                g.fill(lx + 2, optY, lx + lw - 2, optY + OPTION_H, optSelected ? Colors.INPUT_FOCUSED : Colors.ELEMENT_BG_HOVER);

            int tx = lx + 8;
            int ty = optY + OPTION_H / 2 - font.lineHeight / 2;
            g.text(font, options.get(i), tx, ty, Colors.TEXT_PRIMARY, false);
        }
    }

    // ─── Input ────────────────────────────────────────────────────────────────

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean bl) {
        if (event.button() != 0) return;

        if (isOpen) {
            int bw = boxW();
            int bx = x + width - bw - 2;
            int by = y + 2;
            int bh = height - 4;
            if (event.x() >= bx && event.x() < bx + bw && event.y() >= by && event.y() < by + bh) {
                playClickSound();
                isOpen = false;
                return;
            }

            // Check for option selection first.
            int lw = listW();
            int lx = x + width - lw - 2;
            int ly = y + height + 2;
            for (int i = 0; i < options.size(); i++) {
                int optY = ly + 2 + i * OPTION_H;
                if (event.x() >= lx && event.x() <= lx + lw && event.y() >= optY && event.y() <= optY + OPTION_H) {
                    String previous = current;
                    current = options.get(i);
                    isOpen  = false;
                    playClickSound();
                    if (onChange != null && !current.equals(previous)) onChange.run();
                    return;
                }
            }
            // Click anywhere else closes the list.
            isOpen = false;
            return;
        }

        // Toggle open when the collapsed box is clicked.
        int bw = boxW();
        int bx = x + width - bw - 2;
        if (event.x() >= bx && event.x() <= bx + bw && event.y() >= y && event.y() <= y + height) {
            isOpen = true;
            playClickSound();
        }
    }

    // ─── Config ───────────────────────────────────────────────────────────────

    @Override
    public void saveToConfig(JsonObject json) { json.addProperty(configKey(), current); }

    @Override
    public void loadFromConfig(JsonObject json) {
        if (json.has(configKey())) {
            String saved = json.get(configKey()).getAsString();
            if (options.contains(saved)) current = saved;
        }
    }

    @Override
    public void resetToDefault() { current = defaultOption; isOpen = false; }
}