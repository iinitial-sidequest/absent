package net.noah.absent.client.gui.widget;

import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.Colors;

import static net.noah.absent.client.gui.GuiUtil.playClickSound;

public class ToggleWidget extends Widget {

    private static final int PILL_W = 32;
    private static final int PILL_H = 14;
    private static final int KNOB_W = 10;
    private static final int KNOB_H = 10;

    private boolean enabled;
    private final boolean defaultValue;

    public ToggleWidget(String name, Category category, boolean defaultValue) {
        super(name, category);
        this.defaultValue = defaultValue;
        this.enabled      = defaultValue;
    }

    public boolean isEnabled() { return enabled; }
    public void    toggle()    { enabled = !enabled; }

    private boolean isToggleHovered(double mouseX, double mouseY) {
        int px = x + width - PILL_W - 2;
        int py = y + height / 2 - PILL_H / 2;
        return mouseX >= px && mouseX < px + PILL_W && mouseY >= py && mouseY < py + PILL_H;
    }

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        renderRowBg(g, isHovered(mouseX, mouseY), height);
        renderLabel(g);

        int pillX = x + width - PILL_W - 2;
        int pillY = y + height / 2 - PILL_H / 2;
        boolean pillHovered = mouseX >= pillX && mouseX < pillX + PILL_W && mouseY >= pillY && mouseY < pillY + PILL_H;

        int pillColor = enabled
                ? (pillHovered ? Colors.TOGGLE_ON_HOVER : Colors.TOGGLE_ON)
                : (pillHovered ? Colors.TOGGLE_OFF_HOVER : Colors.TOGGLE_OFF);
        fillRounded(g, pillX, pillY, PILL_W, PILL_H, pillColor, 3);

        int knobX = enabled ? pillX + PILL_W - KNOB_W - 2 : pillX + 2;
        int knobY = pillY + PILL_H / 2 - KNOB_H / 2;
        fillRounded(g, knobX, knobY, KNOB_W, KNOB_H, Colors.KNOB, 3);
    }

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean bl) {
        if (event.button() == 0 && isToggleHovered(event.x(), event.y())) {
            toggle();
            playClickSound();
        }
    }

    @Override
    public void saveToConfig(JsonObject json) {
        json.addProperty(configKey(), enabled);
    }

    @Override
    public void loadFromConfig(JsonObject json) {
        if (json.has(configKey())) enabled = json.get(configKey()).getAsBoolean();
    }

    @Override
    public void resetToDefault() { enabled = defaultValue; }
}