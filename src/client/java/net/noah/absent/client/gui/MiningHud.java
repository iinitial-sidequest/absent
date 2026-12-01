package net.noah.absent.client.gui;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.noah.absent.client.macro.MacroManager;
import net.noah.absent.client.macro.Mining;

import java.util.Locale;

/**
 * Small stats badge for the Gemstone Powder macro (state, timer, chests looted, chests per hour).
 * Separate from AbsentHUD so the Farming HUD is untouched. Sits under the recorder's REC badge.
 */
public final class MiningHud {

    private static final Identifier ID = Identifier.fromNamespaceAndPath("absent", "mining_hud");

    private MiningHud() {}

    public static void register() {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, ID, MiningHud::render);
    }

    private static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        Mining m = Mining.getActive();
        if (m == null || !(MacroManager.isRunning() || MacroManager.isPaused())) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        long s = m.getElapsedMs() / 1000;
        String line1 = String.format(Locale.ROOT, "%s  %s  %d:%02d:%02d",
                Mining.MACRO_NAME, m.getPhaseLabel(), s / 3600, (s / 60) % 60, s % 60);
        String line2 = String.format(Locale.ROOT, "Chests %d   %,.0f / hr", m.getChestsLooted(), m.getChestsPerHour());

        var font = mc.font;
        int x = 6, y = 24;
        int w = Math.max(font.width(line1), font.width(line2)) + 12;
        int h = 26;

        g.fill(x, y, x + w, y + h, 0x99000000);
        g.text(font, line1, x + 6, y + 4, 0xFFFFFFFF, false);
        g.text(font, line2, x + 6, y + 15, 0xFFB8B8B8, false);
    }
}
