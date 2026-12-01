package net.noah.absent.client.gui.panel;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.noah.absent.client.gui.GuiUtil;

public abstract class Panel {

    protected int x;
    protected int y;
    protected int width;
    protected int height;

    public Panel(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    public abstract void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta);

    public void mouseClicked(MouseButtonEvent event, boolean bl) {}
    public void mouseReleased(MouseButtonEvent event) {}
    public void mouseScrolled(double mouseX, double mouseY, double delta) {}
    public void keyPressed(KeyEvent event) {}
    public void charTyped(CharacterEvent event) {}

    public boolean isHovered(double mouseX, double mouseY) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    /** Delegates to {@link GuiUtil#fillRounded} — available to all subclasses. */
    protected void fillRounded(GuiGraphicsExtractor g, int rx, int ry, int rw, int rh, int color, int r) {
        GuiUtil.fillRounded(g, rx, ry, rw, rh, color, r);
    }
}