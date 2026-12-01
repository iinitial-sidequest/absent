package net.noah.absent.client.gui.widget;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.Colors;
import org.lwjgl.glfw.GLFW;

import static net.noah.absent.client.gui.GuiUtil.playClickSound;

public class DoubleSliderWidget extends Widget {

    private static final int TRACK_H  = 4;
    private static final int KNOB_W   = 4;
    private static final int KNOB_H   = 12;
    private static final int ROW_GAP  = 7;
    private static final int KNOB_PAD = 4; // extra hit padding on each side of a knob

    private float minValue;
    private float maxValue;
    private final float defaultMin;
    private final float defaultMax;
    private final float min;
    private final float max;
    private final float increment;

    private boolean draggingMin = false;
    private boolean draggingMax = false;

    // Each box has its own editing state so Tab / clicking between them works cleanly.
    private boolean editingMin  = false;
    private boolean editingMax  = false;
    private String  editTextMin = "";
    private String  editTextMax = "";

    public DoubleSliderWidget(String name, Category category,
                              float defaultMin, float defaultMax,
                              float min, float max) {
        this(name, category, defaultMin, defaultMax, min, max, 0.1f);
    }

    public DoubleSliderWidget(String name, Category category,
                              float defaultMin, float defaultMax,
                              float min, float max, float increment) {
        super(name, category);
        this.min        = min;
        this.max        = max;
        this.increment  = increment;
        this.defaultMin = clamp(snap(defaultMin));
        this.defaultMax = clamp(snap(defaultMax));
        this.minValue   = this.defaultMin;
        this.maxValue   = this.defaultMax;
        enforceConstraints();
    }

    public float getMinValue() { return minValue; }
    public float getMaxValue() { return maxValue; }

    @Override
    public int getHeight() { return height > 0 ? height : 20 + ROW_GAP + KNOB_H; }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private float clamp(float v)  { return Math.max(min, Math.min(max, v)); }

    private float snap(float v) {
        float steps = (v - min) / increment;
        return min + Math.round(steps) * increment;
    }

    private String format(float v) {
        return increment >= 1f ? String.valueOf((int) v) : String.format("%.1f", v);
    }

    /** Ensures minValue < maxValue by at least one increment step. */
    private void enforceConstraints() {
        if (minValue >= maxValue) maxValue = clamp(snap(minValue + increment));
        if (maxValue <= minValue) minValue = clamp(snap(maxValue - increment));
    }

    // ── Layout helpers ────────────────────────────────────────────────────────

    /** Width of one input box, capped so both boxes always fit inside the control area. */
    private int boxW(String text) {
        var font    = Minecraft.getInstance().font;
        int sepRoom = font.width("–") + 8; // separator + side gaps
        int maxEach = (controlW() - sepRoom) / 2;
        return Math.max(28, Math.min(maxEach, font.width(text) + 16));
    }

    private int trackX() { return x + 4; }
    private int trackW() { return width - 8; }
    private int trackY() { return y + height / 2 + ROW_GAP; }
    private int knobY()  { return trackY() - KNOB_H / 2 + TRACK_H / 2; }

    private int minKnobX() {
        float pct = (minValue - min) / (max - min);
        return trackX() + (int)(trackW() * pct) - KNOB_W / 2;
    }

    private int maxKnobX() {
        float pct = (maxValue - min) / (max - min);
        return trackX() + (int)(trackW() * pct) - KNOB_W / 2;
    }

    private boolean isMinKnobHovered(double mx, double my) {
        int kx = minKnobX(), ky = knobY();
        return mx >= kx - KNOB_PAD && mx < kx + KNOB_W + KNOB_PAD
                && my >= ky && my < ky + KNOB_H;
    }

    private boolean isMaxKnobHovered(double mx, double my) {
        int kx = maxKnobX(), ky = knobY();
        return mx >= kx - KNOB_PAD && mx < kx + KNOB_W + KNOB_PAD
                && my >= ky && my < ky + KNOB_H;
    }

    // ── Rendering ─────────────────────────────────────────────────────────────

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        renderRowBg(g, isHovered(mouseX, mouseY), getHeight());
        renderLabel(g);

        var font = Minecraft.getInstance().font;

        // ── Two input boxes ───────────────────────────────────────────────────
        String minText = editingMin ? editTextMin : format(minValue);
        String maxText = editingMax ? editTextMax : format(maxValue);
        int bwMin = boxW(minText);
        int bwMax = boxW(maxText);
        int sepW  = font.width("–");

        // Right-aligned layout: [minBox] [–] [maxBox] flush to right edge
        int bxMax = x + width - bwMax - 2;
        int bxSep = bxMax - sepW - 4;
        int bxMin = bxSep - bwMin - 4;
        int by    = y + 2;
        int bh    = 14;
        int ty    = by + bh / 2 - font.lineHeight / 2;

        // Min box
        boolean minBoxHov = !editingMin
                && mouseX >= bxMin && mouseX < bxMin + bwMin
                && mouseY >= by && mouseY < by + bh;
        fillRounded(g, bxMin, by, bwMin, bh,
                editingMin ? Colors.INPUT_EDITING : minBoxHov ? Colors.INPUT_FOCUSED : Colors.INPUT_BG, 3);
        int txMin = bxMin + (bwMin - font.width(minText)) / 2;
        g.text(font, minText, txMin, ty, Colors.TEXT_PRIMARY, false);
        if (editingMin && System.currentTimeMillis() % 1000 < 500) {
            int cx = txMin + font.width(editTextMin);
            g.fill(cx, ty, cx + 1, ty + font.lineHeight, Colors.TEXT_PRIMARY);
        }

        // Separator
        g.text(font, "–", bxSep, ty, Colors.TEXT_SECONDARY, false);

        // Max box
        boolean maxBoxHov = !editingMax
                && mouseX >= bxMax && mouseX < bxMax + bwMax
                && mouseY >= by && mouseY < by + bh;
        fillRounded(g, bxMax, by, bwMax, bh,
                editingMax ? Colors.INPUT_EDITING : maxBoxHov ? Colors.INPUT_FOCUSED : Colors.INPUT_BG, 3);
        int txMax = bxMax + (bwMax - font.width(maxText)) / 2;
        g.text(font, maxText, txMax, ty, Colors.TEXT_PRIMARY, false);
        if (editingMax && System.currentTimeMillis() % 1000 < 500) {
            int cx = txMax + font.width(editTextMax);
            g.fill(cx, ty, cx + 1, ty + font.lineHeight, Colors.TEXT_PRIMARY);
        }

        // ── Track ─────────────────────────────────────────────────────────────
        int tX = trackX(), tY = trackY(), tW = trackW();
        fillRounded(g, tX, tY, tW, TRACK_H, Colors.SLIDER_TRACK, 2);

        // Tick marks
        int steps = (int)((max - min) / increment);
        if (steps <= 32) {
            for (int step = 1; step < steps; step++) {
                int stepX = Math.round(tX + ((float) tW / steps) * step) - 1;
                g.fill(stepX, tY + 1, stepX + 1, tY + TRACK_H - 1, Colors.TEXT_PRIMARY);
            }
        }

        // Update drag — max checked before min so it wins when knobs are stacked
        if (draggingMax) {
            float pct = Math.max(0, Math.min(1, (mouseX - tX) / (float) tW));
            float candidate = clamp(snap(min + pct * (max - min)));
            maxValue = Math.max(candidate, clamp(snap(minValue + increment)));
        } else if (draggingMin) {
            float pct = Math.max(0, Math.min(1, (mouseX - tX) / (float) tW));
            float candidate = clamp(snap(min + pct * (max - min)));
            minValue = Math.min(candidate, clamp(snap(maxValue - increment)));
        }

        // Green fill between the two knobs
        int fillStart = trackX() + (int)(tW * (minValue - min) / (max - min));
        int fillEnd   = trackX() + (int)(tW * (maxValue - min) / (max - min));
        if (fillEnd > fillStart)
            fillRounded(g, fillStart, tY, fillEnd - fillStart, TRACK_H, Colors.SLIDER_FILL, 2);

        // ── Knobs ─────────────────────────────────────────────────────────────
        int ky = knobY();
        boolean minHov = isMinKnobHovered(mouseX, mouseY);
        boolean maxHov = isMaxKnobHovered(mouseX, mouseY);

        // Draw min knob first so max renders on top when they overlap
        fillRounded(g, minKnobX(), ky, KNOB_W, KNOB_H,
                draggingMin || minHov ? Colors.SLIDER_FILL : Colors.KNOB, 2);
        fillRounded(g, maxKnobX(), ky, KNOB_W, KNOB_H,
                draggingMax || maxHov ? Colors.SLIDER_FILL : Colors.KNOB, 2);
    }

    // ── Input ─────────────────────────────────────────────────────────────────

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean bl) {
        if (event.button() != 0) return;

        var font = Minecraft.getInstance().font;
        String minText = editingMin ? editTextMin : format(minValue);
        String maxText = editingMax ? editTextMax : format(maxValue);
        int bwMin = boxW(minText);
        int bwMax = boxW(maxText);
        int sepW  = font.width("–");
        int bxMax = x + width - bwMax - 2;
        int bxSep = bxMax - sepW - 4;
        int bxMin = bxSep - bwMin - 4;
        int by    = y + 2;
        int bh    = 14;

        // Min box
        if (event.x() >= bxMin && event.x() < bxMin + bwMin
                && event.y() >= by && event.y() < by + bh) {
            if (!editingMin) { editingMin = true; editTextMin = format(minValue); playClickSound(); }
            editingMax = false;
            return;
        }

        // Max box
        if (event.x() >= bxMax && event.x() < bxMax + bwMax
                && event.y() >= by && event.y() < by + bh) {
            if (!editingMax) { editingMax = true; editTextMax = format(maxValue); playClickSound(); }
            editingMin = false;
            return;
        }

        // Click outside boxes — commit any open edit silently and return
        if (editingMin) { finishEditingMin(); return; }
        if (editingMax) { finishEditingMax(); return; }

        // Knob drag — check max first so it's grabbable when knobs are close/overlapping
        if (isMaxKnobHovered(event.x(), event.y())) {
            draggingMax = true;
            playClickSound();
            return;
        }
        if (isMinKnobHovered(event.x(), event.y())) {
            draggingMin = true;
            playClickSound();
        }
    }

    @Override
    public void mouseReleased(MouseButtonEvent event) {
        if (event.button() == 0) { draggingMin = false; draggingMax = false; }
    }

    @Override
    public void keyPressed(KeyEvent event) {
        if (editingMin) {
            switch (event.key()) {
                case GLFW.GLFW_KEY_ENTER     -> finishEditingMin();
                case GLFW.GLFW_KEY_ESCAPE    -> { editingMin = false; editTextMin = ""; }
                case GLFW.GLFW_KEY_BACKSPACE -> {
                    if (!editTextMin.isEmpty())
                        editTextMin = editTextMin.substring(0, editTextMin.length() - 1);
                }
            }
        } else if (editingMax) {
            switch (event.key()) {
                case GLFW.GLFW_KEY_ENTER     -> finishEditingMax();
                case GLFW.GLFW_KEY_ESCAPE    -> { editingMax = false; editTextMax = ""; }
                case GLFW.GLFW_KEY_BACKSPACE -> {
                    if (!editTextMax.isEmpty())
                        editTextMax = editTextMax.substring(0, editTextMax.length() - 1);
                }
            }
        }
    }

    @Override
    public void charTyped(CharacterEvent event) {
        char c = event.codepointAsString().charAt(0);
        if (!Character.isDigit(c) && c != '.' && c != '-') return;

        if (editingMin) {
            if (c == '.' && editTextMin.contains(".")) return;
            if (c == '-' && !editTextMin.isEmpty())    return;
            editTextMin += c;
        } else if (editingMax) {
            if (c == '.' && editTextMax.contains(".")) return;
            if (c == '-' && !editTextMax.isEmpty())    return;
            editTextMax += c;
        }
    }

    private void finishEditingMin() {
        try {
            float snapped = clamp(snap(Float.parseFloat(editTextMin)));
            // Must stay strictly below maxValue by at least one step
            minValue = Math.min(snapped, clamp(snap(maxValue - increment)));
        } catch (NumberFormatException ignored) {}
        editingMin  = false;
        editTextMin = "";
    }

    private void finishEditingMax() {
        try {
            float snapped = clamp(snap(Float.parseFloat(editTextMax)));
            // Must stay strictly above minValue by at least one step
            maxValue = Math.max(snapped, clamp(snap(minValue + increment)));
        } catch (NumberFormatException ignored) {}
        editingMax  = false;
        editTextMax = "";
    }

    // ── Config ────────────────────────────────────────────────────────────────

    @Override
    public void saveToConfig(JsonObject json) {
        json.addProperty(configKey() + ".min", minValue);
        json.addProperty(configKey() + ".max", maxValue);
    }

    @Override
    public void loadFromConfig(JsonObject json) {
        if (json.has(configKey() + ".min"))
            minValue = clamp(snap(json.get(configKey() + ".min").getAsFloat()));
        if (json.has(configKey() + ".max"))
            maxValue = clamp(snap(json.get(configKey() + ".max").getAsFloat()));
        enforceConstraints();
    }

    @Override
    public void resetToDefault() {
        minValue = defaultMin;
        maxValue = defaultMax;
        enforceConstraints();
    }
}