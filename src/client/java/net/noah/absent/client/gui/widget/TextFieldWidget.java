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

public class TextFieldWidget extends Widget {

    private String  value;
    private final String defaultValue;
    private boolean editing = false;

    public TextFieldWidget(String name, Category category, String defaultValue) {
        super(name, category);
        this.defaultValue = defaultValue;
        this.value        = defaultValue;
    }

    public String getValue() { return value; }

    /** Width of the input box — dynamic, grows with the text it contains. */
    private int boxW() {
        return Math.min(controlW(), Math.max(40, Minecraft.getInstance().font.width(value) + 16));
    }

    private boolean isFieldHovered(double mouseX, double mouseY) {
        int bw = boxW();
        int bh = height - 4;
        int bx = x + width - bw - 2;
        int by = y + 2;
        return mouseX >= bx && mouseX < bx + bw && mouseY >= by && mouseY < by + bh;
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        renderRowBg(g, isHovered(mouseX, mouseY), height);
        renderLabel(g);

        int bw = boxW();
        int bh = height - 4;
        int bx = x + width - bw - 2;
        int by = y + 2;

        boolean boxHovered = !editing
                && mouseX >= bx && mouseX <= bx + bw
                && mouseY >= by && mouseY <= by + bh;
        int boxColor = editing ? Colors.INPUT_EDITING : boxHovered ? Colors.INPUT_FOCUSED : Colors.INPUT_BG;
        fillRounded(g, bx, by, bw, bh, boxColor, 3);

        var font = Minecraft.getInstance().font;
        int tx = bx + (bw - font.width(value)) / 2;
        int ty = by + bh / 2 - font.lineHeight / 2;
        g.text(font, value, tx, ty, Colors.TEXT_PRIMARY, false);

        if (editing && System.currentTimeMillis() % 1000 < 500) {
            int cursorX = tx + font.width(value);
            g.fill(cursorX, ty, cursorX + 1, ty + font.lineHeight, Colors.TEXT_PRIMARY);
        }
    }

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean bl) {
        boolean hit = event.button() == 0 && isFieldHovered(event.x(), event.y());
        if (hit) playClickSound();
        editing = hit;
    }

    @Override
    public void charTyped(CharacterEvent event) {
        if (editing && event.isAllowedChatCharacter()) value += event.codepointAsString();
    }

    @Override
    public void keyPressed(KeyEvent event) {
        if (!editing) return;
        if (event.key() == GLFW.GLFW_KEY_BACKSPACE && !value.isEmpty())
            value = value.substring(0, value.length() - 1);
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) editing = false;
    }

    @Override
    public void saveToConfig(JsonObject json) { json.addProperty(configKey(), value); }

    @Override
    public void loadFromConfig(JsonObject json) {
        if (json.has(configKey())) value = json.get(configKey()).getAsString();
    }

    @Override
    public void resetToDefault() { value = defaultValue; editing = false; }
}