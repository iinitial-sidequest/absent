package net.noah.absent.client.macro.mining;

/**
 * Turns the macro's once-per-tick (20 Hz) aim targets into continuous per-frame camera motion.
 *
 * Why: applying a rotation once per tick makes the view jump 20 times a second and sit still in between
 * (at 260 fps that is 12 identical frames per jump), which looks nothing like a mouse. A hand produces a
 * steady stream of tiny movements every frame (the recording shows ~640 mouse events / s, ~170 deg/s while
 * moving, with frame-to-frame speed changing by only ~10 %).
 *
 * How, in two stages:
 *  1. The target is INTERPOLATED between consecutive tick targets (like vanilla does for entities), so the
 *     goal the camera chases is a continuous polyline rather than a staircase.
 *  2. A critically damped spring (exact closed-form step, stable at any frame time) follows that goal. It
 *     has no overshoot, is C1-continuous (no velocity kinks at tick boundaries) and its time constant is
 *     directly the "how quickly does the camera settle" knob.
 *
 * The result is emitted as whole mouse counts with the sub-count remainder carried to the next frame, so
 * motion is both smooth and made of real mouse-sized steps without losing any distance.
 *
 * No Minecraft dependencies (unit-testable). Yaw is unwrapped relative to the current view, so crossing
 * +-180 is handled.
 */
public final class CameraFilter {

    /** Tick length the targets arrive at. */
    public static final double TICK_SEC = 0.05;
    /** Longest frame time integrated in one step; a stall must not fling the camera. */
    private static final double MAX_DT = 0.1;
    /** Hard cap on turn speed (deg/s). The recording peaks around 540 deg/s over 4 ms windows. */
    private static final double MAX_SPEED = 700.0;

    // goal polyline: prev -> cur over one tick, measured from the moment cur was set
    private double prevYaw, prevPitch, curYaw, curPitch;
    private double targetTimeSec;
    private boolean haveTarget;

    private double tau = 0.06;               // spring time constant (s)

    private double velYaw, velPitch;         // deg/s
    private double resYaw, resPitch;         // sub-count remainders (deg)

    /** Camera deltas for one frame (degrees). */
    public double dYaw, dPitch;

    /** Forget everything: the next target is adopted without a history. */
    public void reset() {
        haveTarget = false;
        velYaw = velPitch = 0;
        resYaw = resPitch = 0;
        dYaw = dPitch = 0;
    }

    /**
     * Called once per tick with where the camera should be.
     *
     * @param tauSec how fast to settle onto the target (small = tight tracking, large = lazy)
     * @param curYawNow / curPitchNow the camera's present orientation, used to seed the first target
     */
    public void setTarget(double yaw, double pitch, double tauSec, double nowSec,
                          double curYawNow, double curPitchNow) {
        tau = Math.max(0.005, tauSec);
        double unwrapped = curYawNow + AimMath.wrap(yaw - curYawNow);
        if (!haveTarget) {
            prevYaw = curYawNow;  prevPitch = curPitchNow;   // glide in from where the view is now
            haveTarget = true;
        } else {
            // continue from wherever the goal polyline currently is (never jump)
            double[] g = goalAt(nowSec);
            prevYaw = g[0];  prevPitch = g[1];
        }
        curYaw = unwrapped;
        curPitch = pitch;
        targetTimeSec = nowSec;
    }

    private double[] goalAt(double nowSec) {
        double f = Math.min(1.0, Math.max(0.0, (nowSec - targetTimeSec) / TICK_SEC));
        return new double[]{prevYaw + (curYaw - prevYaw) * f, prevPitch + (curPitch - prevPitch) * f};
    }

    /**
     * Advances one frame. Fills {@link #dYaw} / {@link #dPitch} with the rotation to apply now.
     *
     * @param step degrees per mouse count, or 0 to apply exact (unquantized) angles
     */
    public void frame(double nowSec, double dtSec, double camYaw, double camPitch, double step) {
        dYaw = dPitch = 0;
        if (!haveTarget || dtSec <= 0) return;
        double dt = Math.min(dtSec, MAX_DT);

        double[] g = goalAt(nowSec);
        // the goal's yaw may be several turns away if the camera wrapped; work relative to the camera
        double gYaw = camYaw + AimMath.wrap(g[0] - camYaw);
        double gPitch = g[1];

        double ny = spring(camYaw, gYaw, true, dt);
        double np = spring(camPitch, gPitch, false, dt);

        double wantYaw = ny - camYaw, wantPitch = np - camPitch;
        double cap = MAX_SPEED * dt;
        wantYaw   = Humanizer.clamp(wantYaw, -cap, cap);
        wantPitch = Humanizer.clamp(wantPitch, -cap, cap);

        if (step > 0) {
            double ay = wantYaw + resYaw, ap = wantPitch + resPitch;
            double qy = Math.rint(ay / step) * step, qp = Math.rint(ap / step) * step;
            resYaw = ay - qy;  resPitch = ap - qp;
            dYaw = qy;  dPitch = qp;
        } else {
            dYaw = wantYaw;  dPitch = wantPitch;
        }
    }

    /** Called when pitch hit +-90 and part of the move was cut off, so no stale remainder builds up. */
    public void clearPitchState() { velPitch = 0; resPitch = 0; }

    /** Exact critically damped step toward {@code goal}; returns the new position and updates velocity. */
    private double spring(double pos, double goal, boolean yaw, double dt) {
        double w = 1.0 / tau;
        double v = yaw ? velYaw : velPitch;
        double c1 = pos - goal;
        double c2 = v + w * c1;
        double e = Math.exp(-w * dt);
        double newPos = goal + (c1 + c2 * dt) * e;
        double newVel = (c2 - w * (c1 + c2 * dt)) * e;
        if (yaw) velYaw = newVel; else velPitch = newVel;
        return newPos;
    }
}
