package net.noah.absent.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

public final class GuiUtil {

    private GuiUtil() {}

    /**
     * Fills a rectangle with pixel-rounded corners.
     *
     * @param g     GuiGraphics context
     * @param rx    left edge
     * @param ry    top edge
     * @param rw    width
     * @param rh    height
     * @param color ARGB colour
     * @param r     corner radius in pixels
     */
    public static void fillRounded(GuiGraphicsExtractor g, int rx, int ry, int rw, int rh, int color, int r) {
        g.fill(rx, ry + r, rx + rw, ry + rh - r, color);
        for (int i = 0; i < r; i++) {
            int skip = r - i;
            g.fill(rx + skip, ry + i,          rx + rw - skip, ry + i + 1,  color);
            g.fill(rx + skip, ry + rh - 1 - i, rx + rw - skip, ry + rh - i, color);
        }
    }

    /** Rounded rectangle with a 1px rounded border. */
    public static void fillRoundedBordered(GuiGraphicsExtractor g, int rx, int ry, int rw, int rh,
                                           int fill, int border, int r) {
        fillRounded(g, rx, ry, rw, rh, border, r);
        fillRounded(g, rx + 1, ry + 1, rw - 2, rh - 2, fill, Math.max(0, r - 1));
    }

    public static void playClickSound() {
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f)
        );
    }
}