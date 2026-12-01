package net.noah.absent.client.recorder;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.Locale;

/** Small "REC 12:34" badge in the top-left corner, shown only while recording. */
public final class RecorderHud {

    private static final Identifier ID = Identifier.fromNamespaceAndPath("absent", "recorder_hud");

    private RecorderHud() {}

    public static void register() {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, ID, RecorderHud::render);
    }

    private static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        if (!Recorder.isRecording()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        long s = Recorder.elapsedMs() / 1000;
        String text = String.format(Locale.ROOT, "REC %d:%02d", s / 60, s % 60);

        var font = mc.font;
        int x = 6, y = 6;
        int w = font.width(text) + 18;
        int h = 14;

        g.fill(x, y, x + w, y + h, 0x99000000);
        g.fill(x + 5, y + 4, x + 11, y + 10, 0xFFFF3B3B);
        g.text(font, text, x + 14, y + 3, 0xFFFFFFFF, false);
    }
}
