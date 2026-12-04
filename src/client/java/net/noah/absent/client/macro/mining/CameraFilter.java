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

    // ── Human mode (used while walking round obstacles) ────────────────────────
    // Fitted to the recording's aim moves outside digging (1,526 moves):
    //  - a move is one smooth bell-shaped burst; duration grows with size: ~154 ms at 30 deg, ~285 ms at 90 deg
    //    (duration ~ amplitude^0.56)
    //  - it stops short and a slow correction finishes the job (extra travel after the fast part: ~20 % of a
    //    15-40 deg move, ~7 % of a 40-80 deg move, ~4 % of a bigger one); overshoot is almost never seen
    //  - the path bows sideways by ~6 % of its length (up to ~20 %)
    //  - the view is never perfectly still: a slow drift of a fraction of a degree
    // Targets that move a little become slow corrections; targets that jump start a new burst. Bursts add up
    // (overlapping sub-movements), so changing your mind mid-turn is smooth, not a stop and a restart.
    private static final double MOVE_MIN_DEG = 3.0, MOVE_RESIDUAL_DEG = 8.0, CREEP_MIN_DEG = 0.35;
    private static final double DUR_AT_30 = 0.154, DUR_EXP = 0.56;
    private static final double WANDER_YAW_DEG = 0.35, WANDER_PITCH_DEG = 0.25, WANDER_TAU = 0.35;

    private boolean human, humanSynced;
    private final java.util.ArrayList<double[]> subs = new java.util.ArrayList<>();   // {t0, dur, dYaw, dPitch, bowYaw, bowPitch}
    private double originYaw, originPitch, finalYaw, finalPitch, lastYaw, lastPitch;
    private double lastTargetYaw, lastTargetPitch;
    private double wanderYaw, wanderPitch;
    private final java.util.Random rnd = new java.util.Random();

    /** Switches between the spring (digging, looting) and human-style moves (walking). Switching starts afresh. */
    public void setHuman(boolean on) {
        if (on == human) return;
        human = on;
        humanSynced = false;
        subs.clear();
        haveTarget = false;
        velYaw = velPitch = 0;
        resYaw = resPitch = 0;
    }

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
        humanSynced = false;
        subs.clear();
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
        double unwrapped = curYawNow + AimMath.wrap(yaw - curYawNow);
        if (human) { setHumanTarget(unwrapped, pitch, nowSec, curYawNow, curPitchNow); return; }
        tau = Math.max(0.005, tauSec);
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
        if (human) { frameHuman(nowSec, dtSec, camYaw, camPitch, step); return; }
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
    public void clearPitchState() { velPitch = 0; resPitch = 0; humanSynced = false; subs.clear(); }

    // ── Human mode internals ──────────────────────────────────────────────────

    private void setHumanTarget(double yaw, double pitch, double nowSec, double camYaw, double camPitch) {
        // Start from the real camera, and again whenever something else moved it (a teleport, a rubber-band).
        if (!humanSynced || Math.abs(lastYaw - camYaw) > 2.5 || Math.abs(lastPitch - camPitch) > 2.5) {
            subs.clear();
            originYaw = finalYaw = lastYaw = camYaw;
            originPitch = finalPitch = lastPitch = camPitch;
            lastTargetYaw = yaw; lastTargetPitch = pitch;
            humanSynced = true;
        }
        double ry = yaw - finalYaw, rp = pitch - finalPitch;
        double residual = Math.hypot(ry, rp);
        double shift = Math.hypot(yaw - lastTargetYaw, pitch - lastTargetPitch);
        lastTargetYaw = yaw; lastTargetPitch = pitch;

        if (shift > MOVE_MIN_DEG || residual > MOVE_RESIDUAL_DEG) {
            // a new burst: duration from the size of the move, stopping a little short (the creep finishes it)
            double dur = Humanizer.clamp(DUR_AT_30 * Math.pow(residual / 30.0, DUR_EXP), 0.07, 0.45) * (0.9 + 0.2 * rnd.nextDouble());
            double under = residual < 40 ? 0.08 + 0.14 * rnd.nextDouble() : residual < 80 ? 0.03 + 0.08 * rnd.nextDouble() : 0.01 + 0.05 * rnd.nextDouble();
            double dy = ry * (1 - under), dp = rp * (1 - under), len = Math.hypot(dy, dp);
            double bow = len * 0.06 * rnd.nextGaussian();                   // sideways bow, signed
            double by = len > 1e-6 ? -dp / len * bow : 0, bp = len > 1e-6 ? dy / len * bow : 0;
            subs.add(new double[]{nowSec, dur, dy, dp, by, bp});
            finalYaw += dy; finalPitch += dp;
        } else if (residual > CREEP_MIN_DEG) {
            // a slow correction toward the target
            subs.add(new double[]{nowSec, 0.22 + 0.16 * rnd.nextDouble(), ry, rp, 0, 0});
            finalYaw += ry; finalPitch += rp;
        }
    }

    private void frameHuman(double nowSec, double dtSec, double camYaw, double camPitch, double step) {
        if (!humanSynced || dtSec <= 0) return;
        double dt = Math.min(dtSec, MAX_DT);

        double py = originYaw, pp = originPitch;
        for (java.util.Iterator<double[]> it = subs.iterator(); it.hasNext(); ) {
            double[] s = it.next();
            double u = Humanizer.clamp((nowSec - s[0]) / s[1], 0, 1);
            double e = u * u * u * (10 - 15 * u + 6 * u * u);               // minimum-jerk position profile
            double bowShape = Math.sin(Math.PI * u);
            py += s[2] * e + s[4] * bowShape;
            pp += s[3] * e + s[5] * bowShape;
            if (u >= 1) { originYaw += s[2]; originPitch += s[3]; it.remove(); }
        }

        // slow drift of the hand (mean-reverting noise)
        double th = Math.min(1.0, dt / WANDER_TAU), k = Math.sqrt(2 * th);
        wanderYaw   += th * -wanderYaw   + WANDER_YAW_DEG   * k * rnd.nextGaussian();
        wanderPitch += th * -wanderPitch + WANDER_PITCH_DEG * k * rnd.nextGaussian();
        py += wanderYaw; pp += wanderPitch;

        double cap = MAX_SPEED * dt;
        double wy = Humanizer.clamp(py - lastYaw, -cap, cap), wp = Humanizer.clamp(pp - lastPitch, -cap, cap);
        if (step > 0) { wy = Math.rint(wy / step) * step; wp = Math.rint(wp / step) * step; }
        lastYaw += wy; lastPitch += wp;                                      // what was really sent; the rest carries over
        dYaw = wy; dPitch = wp;
    }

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
