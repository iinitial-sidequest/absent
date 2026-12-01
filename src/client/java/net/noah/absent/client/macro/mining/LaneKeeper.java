package net.noah.absent.client.macro.mining;

import java.util.Random;

/**
 * Keeps the dig on an invisible line (the lane), the way the recording does: the player's sideways
 * error stays around one block (std ~0.9, rarely past 3) over 200-block runs.
 *
 * Two corrections work together:
 *  1. STEERING (pure pursuit). The view's centre heading aims at a point {@link #LOOKAHEAD} blocks ahead
 *     ON the line, so the further off the line you are, the more the heading turns back toward it
 *     (atan(error / lookahead), capped). Because you walk toward where the view is centred, this pulls
 *     you back smoothly and cannot oscillate like a stiff proportional gain would.
 *  2. STRAFE BIAS. Small extra odds of an A tap (when right of the line) or a D tap (when left of it),
 *     which is what a person does when they notice they have drifted.
 *
 * A very small integral term learns any steady sideways push (e.g. unbalanced strafing), and a tiny slow
 * wander keeps the heading from being machine-straight. No Minecraft dependencies.
 */
public final class LaneKeeper {

    /** Aim at a point this many blocks ahead on the line. */
    public static final double LOOKAHEAD = 7.0;
    /** Largest steering offset from the lane heading, degrees. */
    public static final double MAX_STEER = 9.0;
    /** Learned-offset gain: degrees per block of error per tick. */
    public static final double KI = 0.004;
    /** Largest learned offset, degrees. */
    public static final double MAX_BIAS = 4.0;
    /** Strafe-bias strength per block of error, and its cap. */
    private static final double STRAFE_PER_BLOCK = 0.45, STRAFE_MAX = 0.9;
    /** Blocks of error ignored by the strafe bias (human noise). */
    private static final double DEADBAND = 0.25;

    private double integral, steer, wander, strafe;

    /**
     * @param crossBlocks sideways distance from the lane line, positive = to the right of it
     * @return yaw offset in degrees to add to the lane heading (positive = turn right)
     */
    public double step(double crossBlocks, Random rnd) {
        integral = Humanizer.clamp(integral + KI * crossBlocks, -MAX_BIAS, MAX_BIAS);

        double pursuit = -Math.toDegrees(Math.atan2(crossBlocks, LOOKAHEAD));   // right of line -> turn left
        double target = Humanizer.clamp(pursuit - integral, -MAX_STEER, MAX_STEER);
        steer += (target - steer) * 0.08;                                        // ~0.6 s of smoothing

        wander = Humanizer.ouStep(rnd, wander, 0, 0.01, 1.0);                    // slow, small (~1 deg) heading wander

        double err = Math.abs(crossBlocks) < DEADBAND ? 0 : crossBlocks - Math.signum(crossBlocks) * DEADBAND;
        strafe = Humanizer.clamp(-err * STRAFE_PER_BLOCK, -STRAFE_MAX, STRAFE_MAX);

        return steer + wander;
    }

    /** -1..+1, positive = the player should move right (it is left of the line). Updated by {@link #step}. */
    public double strafeBias() { return strafe; }

    public double learnedOffsetDeg() { return -integral; }

    public void reset() { integral = steer = wander = strafe = 0; }
}