package net.noah.absent.client.macro.mining;

import java.util.Random;

/**
 * Keeps the dig on an invisible line (the lane), the way the recording does: the player's sideways
 * error stays around one block (std ~0.9, rarely past 3) over 200-block runs.
 *
 * The correction is STEERING (pure pursuit). The view's centre heading aims at a point {@link #LOOKAHEAD} blocks ahead
 *     ON the line, so the further off the line you are, the more the heading turns back toward it
 *     (atan(error / lookahead), capped). Because you walk toward where the view is centred, this pulls
 *     you back smoothly and cannot oscillate like a stiff proportional gain would.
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
    private double integral, steer, wander;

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

        return steer + wander;
    }

    public double learnedOffsetDeg() { return -integral; }

    public void reset() { integral = steer = wander = 0; }
}