package net.noah.absent.client.macro.mining;

import java.util.Random;

/**
 * Keeps the dig on its lane line, and gives the heading a human-sized wander.
 *
 * Why it needs an integral term: in the recording the direction of travel sits about 6 degrees to
 * the right of where the camera is centred (the camera sweep makes W press more while the view is
 * swung right), and the player cancels it by unconsciously facing a little left of the lane. A
 * pure "steer back toward the line" controller would settle with a permanent sideways error; the
 * integral term learns the steady steering offset instead. No Minecraft dependencies.
 */
public final class LaneKeeper {

    /** Degrees of steering per block of sideways error. */
    public static final double KP = 4.0;
    /** Degrees added to the learned offset per block of error per tick. */
    public static final double KI = 0.03;
    /** Largest steering offset, degrees (the toy physics needs ~12 in the worst case). */
    public static final double MAX_BIAS = 14.0;

    private double integral, bias, wander;

    /**
     * @param crossBlocks sideways distance from the lane line, positive = to the right of it
     * @return yaw offset in degrees to add to the lane heading (positive = turn right)
     */
    public double step(double crossBlocks, Random rnd) {
        integral = Humanizer.clamp(integral + KI * crossBlocks, -MAX_BIAS, MAX_BIAS);
        double target = Humanizer.clamp(-(KP * crossBlocks + integral), -MAX_BIAS, MAX_BIAS);
        bias += (target - bias) * 0.06;
        wander = Humanizer.ouStep(rnd, wander, 0, 0.01, 2.5);   // slow, small heading wander (~5 s memory)
        return bias + wander;
    }

    public double learnedOffsetDeg() { return -integral; }

    public void reset() { integral = bias = wander = 0; }
}
