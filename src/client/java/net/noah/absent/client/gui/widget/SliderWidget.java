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

public class SliderWidget extends Widget {

    private static final int TRACK_H = 4;
    private static final int KNOB_W  = 4;
    private static final int KNOB_H  = 12;
    private static final int ROW_GAP = 7;   // vertical gap between label row and track row

    private float  value;
    private final float defaultValue;
    private final float min;
    private final float max;
    private final float increment;
    private boolean dragging = false;
    private boolean editing  = false;
    private String  editText = "";

    public SliderWidget(String name, Category category, float defaultValue, float min, float max) {
        this(name, category, defaultValue, min, max, 0.1f);
    }

    public SliderWidget(String name, Category category, float defaultValue, float min, float max, float increment) {
        super(name, category);
        this.min          = min;
        this.max          = max;
        this.increment    = increment;
        this.defaultValue = clamp(defaultValue);
        this.value        = clamp(defaultValue);
    }

    public float getValue()        { return value; }
    public void  setValue(float v) { this.value = clamp(snap(v)); }

    @Override
    public int getHeight() { return height > 0 ? height : 20 + ROW_GAP + KNOB_H; }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private float clamp(float v) { return Math.max(min, Math.min(max, v)); }

    private float snap(float v) {
        float steps = (v - min) / increment;
        return min + Math.round(steps) * increment;
    }

    private String format(float v) {
        return increment >= 1f ? String.valueOf((int) v) : String.format("%.1f", v);
    }

    private int inputBoxW(String text) {
        return Math.min(controlW(), Math.max(40, Minecraft.getInstance().font.width(text) + 16));
    }

    // ── Rendering ────────────────────────────────────────────────────────────

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        renderRowBg(g, isHovered(mouseX, mouseY), getHeight());
        renderLabel(g);

        // ── Value box ────────────────────────────────────────────────────────
        String displayText = editing ? editText : format(value);
        int bw = inputBoxW(displayText);
        int bx = x + width - bw - 2;
        int by = y + 2;
        int bh = 14;

        boolean boxHovered = !editing && mouseX >= bx && mouseX < bx + bw && mouseY >= by && mouseY < by + bh;
        int boxColor = editing ? Colors.INPUT_EDITING : boxHovered ? Colors.INPUT_FOCUSED : Colors.INPUT_BG;
        fillRounded(g, bx, by, bw, bh, boxColor, 3);

        var font = Minecraft.getInstance().font;
        int tx = bx + (bw - font.width(displayText)) / 2;
        int ty = by + bh / 2 - font.lineHeight / 2;
        g.text(font, displayText, tx, ty, Colors.TEXT_PRIMARY, false);

        if (editing && System.currentTimeMillis() % 1000 < 500) {
            int cx = bx + (bw - font.width(editText)) / 2 + font.width(editText);
            g.fill(cx, ty, cx + 1, ty + font.lineHeight, Colors.TEXT_PRIMARY);
        }

        // ── Track ────────────────────────────────────────────────────────────
        int trackX = x + 4;
        int trackY = y + height / 2 + ROW_GAP;
        int trackW = width - 8;

        fillRounded(g, trackX, trackY, trackW, TRACK_H, Colors.SLIDER_TRACK, 2);

        int steps = (int) ((max - min) / increment);
        if (steps <= 32) {
            for (int step = 1; step <= steps - 1; step++) {
                int stepX = Math.round(trackX + ((float) trackW / ((max - min) / increment)) * step) - 1;
                g.fill(stepX, trackY + 1, stepX + 1, trackY + TRACK_H - 1, Colors.TEXT_PRIMARY);
            }
        }

        if (dragging) {
            float pct = Math.max(0, Math.min(1, (mouseX - trackX) / (float) trackW));
            setValue(min + pct * (max - min));
        }

        float percent = (value - min) / (max - min);
        int filled = (int)(trackW * percent);
        if (filled > 0) fillRounded(g, trackX, trackY, filled, TRACK_H, Colors.SLIDER_FILL, 2);

        // ── Knob ─────────────────────────────────────────────────────────────
        int knobX = trackX + filled - KNOB_W / 2;
        int knobY = y + height / 2 + ROW_GAP - KNOB_H / 2 + TRACK_H / 2;
        fillRounded(g, knobX, knobY, KNOB_W, KNOB_H, Colors.KNOB, 2);
    }

    // ── Input ────────────────────────────────────────────────────────────────

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean bl) {
        if (event.button() != 0) return;

        String displayText = editing ? editText : format(value);
        int bw = inputBoxW(displayText);
        int bx = x + width - bw - 2;
        int by = y + 2;
        int bh = 14;

        if (event.x() >= bx && event.x() <= bx + bw && event.y() >= by && event.y() <= by + bh) {
            if (editing) { finishEditing(); playClickSound(); }
            else { editing = true; editText = format(value); playClickSound(); }
            return;
        }
        if (editing) { finishEditing(); return; }

        int trackX = x + 4;
        int trackW = width - 8;
        int knobY  = y + height / 2 + ROW_GAP - KNOB_H / 2 + TRACK_H / 2;
        if (event.x() >= trackX && event.x() <= trackX + trackW && event.y() >= knobY  && event.y() <= knobY  + KNOB_H) {
            playClickSound();
            dragging = true;
        }
    }

    @Override
    public void mouseReleased(MouseButtonEvent event) {
        if (event.button() == 0) dragging = false;
    }

    @Override
    public void keyPressed(KeyEvent event) {
        if (!editing) return;
        switch (event.key()) {
            case GLFW.GLFW_KEY_ENTER   -> finishEditing();
            case GLFW.GLFW_KEY_ESCAPE  -> { editing = false; editText = ""; }
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (!editText.isEmpty()) editText = editText.substring(0, editText.length() - 1);
            }
        }
    }

    @Override
    public void charTyped(CharacterEvent event) {
        if (!editing) return;
        char c = event.codepointAsString().charAt(0);
        if (!Character.isDigit(c) && c != '.' && c != '-') return;
        if (c == '.' && editText.contains(".")) return;
        if (c == '-' && !editText.isEmpty()) return;
        editText += c;
    }

    private void finishEditing() {
        try { setValue(Float.parseFloat(editText)); } catch (NumberFormatException ignored) {}
        editing  = false;
        editText = "";
    }

    // ── Config ───────────────────────────────────────────────────────────────

    @Override
    public void saveToConfig(JsonObject json) {
        json.addProperty(configKey(), value);
    }

    @Override
    public void loadFromConfig(JsonObject json) {
        if (json.has(configKey())) setValue(json.get(configKey()).getAsFloat());
    }

    @Override
    public void resetToDefault() { setValue(defaultValue); }
}