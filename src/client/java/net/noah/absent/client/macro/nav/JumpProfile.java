package net.noah.absent.client.macro.nav;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

/**
 * What the player can do right now, taking Jump Boost into account: how high a jump reaches (so how many blocks a
 * single ASCEND may climb) and how far a drop can be before it hurts (vanilla: 3 blocks plus one per boost level).
 */
public record JumpProfile(int level, int maxRise, int maxFall) {

    /** No potion: one block up, three blocks down. */
    public static final JumpProfile PLAIN = of(0);

    private static final int MAX_RISE_CAP = 3, MAX_FALL_CAP = 10;

    public static JumpProfile of(LocalPlayer p) {
        MobEffectInstance e = p.getEffect(MobEffects.JUMP_BOOST);
        return of(e == null ? 0 : e.getAmplifier() + 1);
    }

    public static JumpProfile of(int level) {
        int rise = (int) Math.floor(jumpHeight(level) - 0.1);        // keep a little margin over the block edge
        return new JumpProfile(level,
                Math.max(1, Math.min(MAX_RISE_CAP, rise)),
                Math.min(MAX_FALL_CAP, 3 + level));
    }

    /** Peak height (blocks) of a vanilla jump: launch speed 0.42 + 0.1 per level, gravity 0.08, drag 0.98. */
    static double jumpHeight(int level) {
        double v = 0.42 + 0.1 * level, y = 0, max = 0;
        for (int i = 0; i < 80 && v > 0; i++) {
            y += v;
            max = Math.max(max, y);
            v = (v - 0.08) * 0.98;
        }
        return max;
    }
}
