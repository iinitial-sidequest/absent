package net.noah.absent.client.macro.mining;

import java.util.Random;

/**
 * Keeps the dig on an invisible line (the lane), the way the recording does: the player's sideways
 * error stays around one block (std ~0.9, rarely past 3) over 200-block runs.
 *
 * The correction is STEERING. The view's centre heading is offset from the lane heading so that the way the
 * player actually TRAVELS points at a spot {@link #LOOKAHEAD} blocks ahead on the line (pure pursuit: the
 * further off the line, the more the travel direction turns back toward it). The key mix of a sweep does not
 * move you exactly where the view points (the strafe method travels several degrees off its view, and by a
 * different amount at each amplitude), so the offset is learned from the measured travel direction: it keeps
 * adding the difference between the wanted and the measured travel angle until they agree. That loop acts on a
 * heading, not a position, so it settles instead of swinging.
 *
 * A tiny slow wander keeps the heading from being machine-straight. No Minecraft dependencies.
 */
public final class LaneKeeper {

    /** Aim at a point this many blocks ahead on the line. */
    public static final double LOOKAHEAD = 7.0;
    /** Largest travel angle asked for, degrees. */
    public static final double MAX_PURSUIT = 14.0;
    /** Learned offset: fraction of the heading error added per tick. */
    public static final double KH = 0.006;
    /** Largest offset from the lane heading, degrees. */
    public static final double MAX_OFFSET = 14.0;
    private double offset, steer, wander, prior;

    /** Where the offset starts (and restarts) before anything has been measured. */
    public void setPrior(double deg) { prior = deg; }

    /**
     * @param crossBlocks sideways distance from the lane line, positive = to the right of it
     * @param travelDeg   measured travel direction relative to the lane (positive = drifting right), or NaN
     * @return yaw offset in degrees to add to the lane heading (positive = turn right)
     */
    public double step(double crossBlocks, double travelDeg, Random rnd) {
        double want = Humanizer.clamp(-Math.toDegrees(Math.atan2(crossBlocks, LOOKAHEAD)), -MAX_PURSUIT, MAX_PURSUIT);
        if (!Double.isNaN(travelDeg)) {
            offset = Humanizer.clamp(offset + KH * (want - travelDeg), -MAX_OFFSET, MAX_OFFSET);
        }
        steer += (offset - steer) * 0.08;                                        // ~0.6 s of smoothing
        wander = Humanizer.ouStep(rnd, wander, 0, 0.01, 1.0);                    // slow, small (~1 deg) heading wander
        return steer + wander;
    }

    public double learnedOffsetDeg() { return offset; }

    public void reset() { offset = steer = prior; wander = 0; }
}
