package net.noah.absent.client.macro.mining;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;

/**
 * The master oscillator behind the digging motion, fitted to a recorded session.
 *
 * ONE phase drives the camera AND the keys, so they stay phase-locked the way they are for a human.
 * Two methods were seen in the recording and both are modelled:
 *
 * FORWARD (the method used for the last two thirds of the session, and the default)
 *  - Camera loop: yaw swings ~22 deg either side, pitch ~12 deg, pitch 79 deg ahead of yaw in phase,
 *    one loop every ~0.55 s.
 *  - W is held about 80% of the time: long holds (median 0.6 s, up to ~2 s) broken by short releases
 *    (median 0.2 s).
 *  - A and D are short taps (~0.17 s) in the direction the view is sweeping: A starts ~37 deg after the
 *    yaw's rightmost point, D ~213 deg after it. Not every loop has one (about 1 loop in 3 per key).
 *    The lane keeper nudges the odds (more A taps when you are right of the line, more D when left).
 *
 * STRAFE (the first twenty minutes of the session)
 *  - Yaw ~25 deg / pitch ~13 deg, one loop per ~0.87 s, A and D hand over to each other every loop,
 *    W rides along the left-strafe window.
 *
 * Amplitude and period only drift a little (a few degrees) around their nominal values and are hard
 * clamped, so the sweep looks the same loop after loop.
 *
 * Conventions: phase 0 = yaw at its rightmost extreme. {@link #yawOffset()} is degrees to the
 * right (+); {@link #pitchOffset()} is degrees DOWN (+), both relative to the caller's centre.
 */
public final class SweepModel {

    /** User-tunable shape of the sweep. */
    public static final class Params {
        /** true = Forward method, false = Strafe method. Read once when the model is created. */
        public boolean forward      = true;
        public double yawAmpDeg     = 22.0;
        public double pitchAmpDeg   = 12.0;
        public double periodSec     = 0.55;
        public double pitchLeadDeg  = 79.0;   // pitch-signal phase minus yaw-signal phase
        public double periodVar     = 0.06;   // stationary log-std of the period
        public double yawAmpVar     = 0.06;   // ~1.3 deg at 22
        public double pitchAmpVar   = 0.06;
        /** Hard limit on how far the amplitude may stray from nominal (log units, 0.12 = about +-12%). */
        public double ampClamp      = 0.12;
        public double periodClamp   = 0.12;
    }

    // ── STRAFE method: A/D handover ───────────────────────────────────────────────────────────
    private static final double H1_MEAN = 156, H_SIGMA = 34;      // A released / D pressed
    private static final double H2_MEAN = 335;                    // D released / A pressed
    private static final double[] OFF_PROBS      = {0, 0.05, 0.10, 0.25, 0.50, 0.75, 0.90, 0.95, 1.0};
    private static final double[] OFF_D_DOWN_MS  = {-45, -27, -19, 0, 24, 45, 75, 105, 165};      // D down after A up
    private static final double[] OFF_A_DOWN_MS  = {-295, -215, -165, -92, -24, 15, 65, 105, 165};  // A down after D up
    private static final double[] W_PROBS    = {0, 0.10, 0.25, 0.50, 0.75, 0.90, 1.0};
    private static final double[] X1_WDOWN_MS = {-183, -83, 4, 148, 217, 297, 397};   // A down minus W down
    private static final double[] X2_WUP_MS   = {-97, -47, 26, 88, 273, 373, 493};   // A up minus W up

    // ── FORWARD method (all measured on the recording) ────────────────────────────────────────
    /** Phase (deg after yaw's rightmost point) at which a left (A) / right (D) tap starts. */
    private static final double F_A_DOWN_PHASE = 37, F_D_DOWN_PHASE = 213, F_TAP_SIGMA = 28;
    /** Tap hold time, ms: median / p10 / p90. */
    private static final double F_TAP_MED = 170, F_TAP_P10 = 85, F_TAP_P90 = 340;
    /** Chance that a given loop has an A / D tap when the lane keeper has no opinion. */
    private static final double F_TAP_BASE = 0.34;
    /** W hold / release times, seconds: median / p10 / p90. */
    private static final double F_WHOLD_MED = 0.60, F_WHOLD_P10 = 0.20, F_WHOLD_P90 = 2.0;
    private static final double F_WGAP_MED  = 0.20, F_WGAP_P10  = 0.10, F_WGAP_P90  = 0.50;

    private static final int KEY_A = 0, KEY_D = 1, KEY_W = 2;

    private static final class Event {
        final double phase; final int key; final boolean down;
        Event(double phase, int key, boolean down) { this.phase = phase; this.key = key; this.down = down; }
    }

    /** Minimum spacing between two consecutive events of the same key, in degrees (~30 ms). */
    private static final double MIN_GAP_DEG = 12;
    /** Longest a single press may last, in degrees. Strafe method values; Forward lets W run long. */
    private static final double[] MAX_PRESS_STRAFE  = {468, 504, 684};
    private static final double[] MAX_PRESS_FORWARD = {400, 400, 6000};
    /** Phase is kept below this by subtracting whole turns (keeps cos() and event times exact). */
    private static final double REBASE_DEG = 3600;

    private final Random rnd;
    private final Params p;
    private final boolean forward;
    private final double[] maxPress;

    /** Continuous (never wrapped) phase in degrees; cycle k spans [360k, 360(k+1)). */
    private double absPhase;
    private long generatedThrough = -1;                       // last cycle whose events were scheduled
    private final ArrayList<Event> queue = new ArrayList<>(); // pending events, sorted by phase
    private final double[] lastScheduled = new double[3];     // per-key monotone guard
    private final double[] lastDown = new double[3];          // when each key was last pressed

    // Forward method: W is a renewal process (hold, release, hold, ...) laid out ahead of time.
    private boolean wSchedDown;
    private double wNextEdge;

    private double lnPeriod, lnYawAmp, lnPitchAmp;
    private double yawOff, pitchOff;
    private boolean keyA, keyD, keyW;

    /** -1..+1, positive = the player needs to move right (see {@link #setStrafeBias}). */
    private double strafeBias;

    public SweepModel(Params params, Random random) {
        this.p = params;
        this.rnd = random;
        this.forward = params.forward;
        this.maxPress = forward ? MAX_PRESS_FORWARD : MAX_PRESS_STRAFE;
        this.absPhase = rnd.nextDouble() * 360.0;
        this.lnPeriod   = Math.log(p.periodSec);
        this.lnYawAmp   = Math.log(p.yawAmpDeg);
        this.lnPitchAmp = Math.log(p.pitchAmpDeg);
        Arrays.fill(lastScheduled, Double.NEGATIVE_INFINITY);
        Arrays.fill(lastDown, Double.NEGATIVE_INFINITY);

        double ph = absPhase;
        if (forward) {
            keyA = false;
            keyD = false;
            keyW = true;
            wSchedDown = true;
            wNextEdge = absPhase + secToDeg(sampleSec(F_WHOLD_MED, F_WHOLD_P10, F_WHOLD_P90) * rnd.nextDouble());
        } else {
            keyA = ph >= H2_MEAN || ph < H1_MEAN;
            keyD = ph >= H1_MEAN + 4 && ph < H2_MEAN;
            keyW = ph >= H2_MEAN - 40 || ph < H1_MEAN - 20;
        }
        ensureGenerated();
        fireEventsUpTo(absPhase);   // drop events that are already in the past
        evaluate();
    }

    public Params params() { return p; }

    /**
     * Lane correction from the lane keeper: -1..+1, positive = the player needs to move RIGHT
     * (it is left of the line), negative = needs to move left. Forward method only: it shifts the
     * odds of an A tap (left) versus a D tap (right) on the next loops.
     */
    public void setStrafeBias(double bias) { this.strafeBias = Humanizer.clamp(bias, -1, 1); }

    /** Advances the model by one step (the macro calls this once per 50 ms tick). */
    public void step(double dtSec) {
        // Memory constants are per step and tuned for the 20 Hz client tick.
        double thetaP = 0.10;   // period: ~0.5 s memory
        double thetaA = 0.04;   // amplitudes: ~1.25 s memory
        double lnP0 = Math.log(p.periodSec), lnY0 = Math.log(p.yawAmpDeg), lnPi0 = Math.log(p.pitchAmpDeg);
        lnPeriod   = Humanizer.ouStep(rnd, lnPeriod,   lnP0,  thetaP, p.periodVar);
        lnYawAmp   = Humanizer.ouStep(rnd, lnYawAmp,   lnY0,  thetaA, p.yawAmpVar);
        lnPitchAmp = Humanizer.ouStep(rnd, lnPitchAmp, lnPi0, thetaA, p.pitchAmpVar);
        // Hard limits: the loop never gets noticeably bigger or smaller than nominal.
        lnPeriod   = Humanizer.clamp(lnPeriod,   lnP0  - p.periodClamp, lnP0  + p.periodClamp);
        lnYawAmp   = Humanizer.clamp(lnYawAmp,   lnY0  - p.ampClamp,    lnY0  + p.ampClamp);
        lnPitchAmp = Humanizer.clamp(lnPitchAmp, lnPi0 - p.ampClamp,    lnPi0 + p.ampClamp);

        absPhase += 360.0 * dtSec / Math.exp(lnPeriod);
        ensureGenerated();
        fireEventsUpTo(absPhase);
        if (absPhase > REBASE_DEG) rebase();
        evaluate();
    }

    /** Schedules every cycle up to one full cycle ahead of the current phase. */
    private void ensureGenerated() {
        long needed = (long) Math.floor(absPhase / 360.0) + 1;
        while (generatedThrough < needed) {
            long k = ++generatedThrough;
            if (forward) generateForwardCycle(k); else generateStrafeCycle(k);
        }
    }

    private double degPerMs() { return 360.0 / (Math.exp(lnPeriod) * 1000.0); }
    private double secToDeg(double sec) { return sec * 1000.0 * degPerMs(); }
    private double sampleSec(double median, double p10, double p90) { return Humanizer.logNormal(rnd, median, p10, p90); }

    // ── FORWARD ───────────────────────────────────────────────────────────────────────────────

    private void generateForwardCycle(long k) {
        double origin = 360.0 * k;

        // A and D taps: only some loops, odds shifted by the lane correction.
        double bias = strafeBias;                       // + = needs to go right
        double pA = Humanizer.clamp(F_TAP_BASE - 0.28 * bias, 0.04, 0.80);
        double pD = Humanizer.clamp(F_TAP_BASE + 0.28 * bias, 0.04, 0.80);
        if (rnd.nextDouble() < pA) scheduleTap(KEY_A, origin + F_A_DOWN_PHASE + F_TAP_SIGMA * rnd.nextGaussian());
        if (rnd.nextDouble() < pD) scheduleTap(KEY_D, origin + F_D_DOWN_PHASE + F_TAP_SIGMA * rnd.nextGaussian());

        // W: lay the hold / release pattern out through the end of this cycle.
        double end = origin + 360.0;
        while (wNextEdge < end) {
            if (wSchedDown) {
                schedule(KEY_W, false, wNextEdge);
                wSchedDown = false;
                wNextEdge = Math.max(wNextEdge, lastScheduled[KEY_W]) + secToDeg(sampleSec(F_WGAP_MED, F_WGAP_P10, F_WGAP_P90));
            } else {
                schedule(KEY_W, true, wNextEdge);
                wSchedDown = true;
                wNextEdge = Math.max(wNextEdge, lastScheduled[KEY_W]) + secToDeg(sampleSec(F_WHOLD_MED, F_WHOLD_P10, F_WHOLD_P90));
            }
        }
    }

    private void scheduleTap(int key, double downPhase) {
        double hold = secToDeg(sampleSec(F_TAP_MED, F_TAP_P10, F_TAP_P90) / 1000.0);
        schedule(key, true, downPhase);
        schedule(key, false, Math.max(downPhase, lastDown[key]) + hold);
    }

    // ── STRAFE (original model) ───────────────────────────────────────────────────────────────

    /**
     * Draws one cycle's events. Phases are NOT wrapped: an edge that jitters past the cycle
     * boundary simply lands in the neighbouring cycle's time span, so no event is ever lost
     * or reordered.
     */
    private void generateStrafeCycle(long k) {
        double origin = 360.0 * k;
        double degPerMs = degPerMs();
        double c1 = H1_MEAN + H_SIGMA * rnd.nextGaussian();
        double c2 = H2_MEAN + H_SIGMA * rnd.nextGaussian();
        double off1 = degPerMs * Humanizer.fromQuantiles(rnd, OFF_PROBS, OFF_D_DOWN_MS);   // D down minus A up
        double off2 = degPerMs * Humanizer.fromQuantiles(rnd, OFF_PROBS, OFF_A_DOWN_MS);   // A down minus D up
        double aUp   = origin + c1 - off1 / 2;
        double dDown = origin + c1 + off1 / 2;
        double dUp   = origin + c2 - off2 / 2;
        double aDown = origin + c2 + off2 / 2;
        double wUp   = aUp   - degPerMs * Humanizer.fromQuantiles(rnd, W_PROBS, X2_WUP_MS);
        double wDown = aDown - degPerMs * Humanizer.fromQuantiles(rnd, W_PROBS, X1_WDOWN_MS);

        schedule(KEY_A, false, aUp);   schedule(KEY_A, true, aDown);
        schedule(KEY_D, true,  dDown); schedule(KEY_D, false, dUp);
        schedule(KEY_W, false, wUp);   schedule(KEY_W, true,  wDown);
    }

    private void schedule(int key, boolean down, double phase) {
        if (!down && lastDown[key] > Double.NEGATIVE_INFINITY) {
            phase = Math.min(phase, lastDown[key] + maxPress[key]);   // cap a runaway press
        }
        phase = Math.max(phase, lastScheduled[key] + MIN_GAP_DEG);
        lastScheduled[key] = phase;
        if (down) lastDown[key] = phase;
        Event e = new Event(phase, key, down);
        int i = queue.size();
        while (i > 0 && queue.get(i - 1).phase > phase) i--;
        queue.add(i, e);
    }

    private void fireEventsUpTo(double phase) {
        int n = 0;
        while (n < queue.size() && queue.get(n).phase <= phase) {
            Event e = queue.get(n++);
            switch (e.key) {
                case KEY_A -> keyA = e.down;
                case KEY_D -> keyD = e.down;
                default    -> keyW = e.down;
            }
        }
        if (n > 0) queue.subList(0, n).clear();
    }

    private void rebase() {
        absPhase -= REBASE_DEG;
        generatedThrough -= (long) (REBASE_DEG / 360.0);
        wNextEdge -= REBASE_DEG;
        for (int i = 0; i < queue.size(); i++) {
            Event e = queue.get(i);
            queue.set(i, new Event(e.phase - REBASE_DEG, e.key, e.down));
        }
        for (int k = 0; k < lastScheduled.length; k++) { lastScheduled[k] -= REBASE_DEG; lastDown[k] -= REBASE_DEG; }
    }

    private void evaluate() {
        double rad = Math.toRadians(absPhase);
        yawOff   = Math.exp(lnYawAmp)   * Math.cos(rad);
        pitchOff = Math.exp(lnPitchAmp) * Math.cos(rad + Math.toRadians(p.pitchLeadDeg));
    }

    public double yawOffset()   { return yawOff; }
    public double pitchOffset() { return pitchOff; }

    /** Yaw offset the sweep will have {@code sec} from now (current period and amplitude held constant). */
    public double yawOffsetAhead(double sec) {
        return Math.exp(lnYawAmp) * Math.cos(Math.toRadians(absPhase + 360.0 * sec / Math.exp(lnPeriod)));
    }

    /** Pitch offset the sweep will have {@code sec} from now. */
    public double pitchOffsetAhead(double sec) {
        return Math.exp(lnPitchAmp)
                * Math.cos(Math.toRadians(absPhase + 360.0 * sec / Math.exp(lnPeriod) + p.pitchLeadDeg));
    }
    public boolean keyA()       { return keyA; }
    public boolean keyD()       { return keyD; }
    public boolean keyW()       { return keyW; }
    public double phaseDeg()    { double a = absPhase % 360.0; return a < 0 ? a + 360.0 : a; }
    public double periodSec()   { return Math.exp(lnPeriod); }
}