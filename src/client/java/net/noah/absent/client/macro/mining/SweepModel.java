package net.noah.absent.client.macro.mining;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;

/**
 * The master oscillator behind the digging motion, fitted to a recorded session.
 *
 * What the recording showed (strafe-heavy method):
 *  - The camera traces a loop: yaw swings ~24 deg either side while pitch swings ~12 deg,
 *    a quarter cycle (about 76 deg) out of phase, one loop every ~0.87 s, always the same direction.
 *  - A and D are phase-locked to that loop (R ~ 0.8): you strafe the way the view is sweeping,
 *    handing over from one key to the other within tens of milliseconds.
 *  - W rides along with the left-strafe window: pressed ~80 ms before A, released ~45 ms before A,
 *    each with a wide spread, so W is held for roughly half of each loop.
 *  - Period and amplitudes wander slowly rather than being constant.
 *
 * So ONE phase drives the camera AND the keys. Every cycle draws fresh, jittered handover
 * events for A, D and W.
 *
 * Conventions: phase 0 = yaw at its rightmost extreme. {@link #yawOffset()} is degrees to the
 * right (+); {@link #pitchOffset()} is degrees DOWN (+), both relative to the caller's centre.
 */
public final class SweepModel {

    /** User-tunable shape of the sweep. Defaults are the measured values (server tick resolution). */
    public static final class Params {
        public double yawAmpDeg     = 24.8;
        public double pitchAmpDeg   = 13.0;
        public double periodSec     = 0.866;
        public double pitchLeadDeg  = 76.0;   // pitch-signal phase minus yaw-signal phase
        public double periodVar     = 0.17;   // stationary log-std of the period
        public double yawAmpVar     = 0.38;
        public double pitchAmpVar   = 0.35;
    }

    // ── A/D handover: each handover has a shared centre phase (cycle-to-cycle jitter) and the two
    //    key edges sit either side of it by the measured offset. ─────────────────────────────
    private static final double H1_MEAN = 156, H_SIGMA = 34;      // A released / D pressed
    private static final double H2_MEAN = 335;                    // D released / A pressed
    // Gap between the two edges of a handover, in milliseconds, as measured quantiles of the recording.
    // Core is tight (tens of ms) with an occasional longer gap (tails trimmed: the raw tail was inflated by
    // unrelated extra key taps being paired up); negative = the second key goes down
    // before the first comes up (overlap).
    private static final double[] OFF_PROBS      = {0, 0.05, 0.10, 0.25, 0.50, 0.75, 0.90, 0.95, 1.0};
    private static final double[] OFF_D_DOWN_MS  = {-45, -27, -19, 0, 24, 45, 75, 105, 165};      // D down after A up
    private static final double[] OFF_A_DOWN_MS  = {-295, -215, -165, -92, -24, 15, 65, 105, 165};  // A down after D up

    // ── W is anchored to A: W down = A down - x1, W up = A up - x2 (milliseconds, measured). ──
    private static final double[] W_PROBS    = {0, 0.10, 0.25, 0.50, 0.75, 0.90, 1.0};
    private static final double[] X1_WDOWN_MS = {-183, -83, 4, 148, 217, 297, 397};   // A down minus W down
    private static final double[] X2_WUP_MS   = {-97, -47, 26, 88, 273, 373, 493};   // A up minus W up

    private static final int KEY_A = 0, KEY_D = 1, KEY_W = 2;

    private static final class Event {
        final double phase; final int key; final boolean down;
        Event(double phase, int key, boolean down) { this.phase = phase; this.key = key; this.down = down; }
    }

    /** Minimum spacing between two consecutive events of the same key, in degrees (~30 ms). */
    private static final double MIN_GAP_DEG = 12;
    /** Longest a single press may last, in degrees (about 1.3 / 1.4 / 1.9 loops for A / D / W: your longest presses). */
    private static final double[] MAX_PRESS_DEG = {468, 504, 684};   // indexed by KEY_A, KEY_D, KEY_W
    /** Phase is kept below this by subtracting whole turns (keeps cos() and event times exact). */
    private static final double REBASE_DEG = 3600;

    private final Random rnd;
    private final Params p;

    /** Continuous (never wrapped) phase in degrees; cycle k spans [360k, 360(k+1)). */
    private double absPhase;
    private long generatedThrough = -1;                       // last cycle whose events were scheduled
    private final ArrayList<Event> queue = new ArrayList<>(); // pending events, sorted by phase
    private final double[] lastScheduled = new double[3];     // per-key monotone guard
    private final double[] lastDown = new double[3];          // when each key was last pressed

    private double lnPeriod, lnYawAmp, lnPitchAmp;
    private double yawOff, pitchOff;
    private boolean keyA, keyD, keyW;

    public SweepModel(Params params, Random random) {
        this.p = params;
        this.rnd = random;
        this.absPhase = rnd.nextDouble() * 360.0;
        this.lnPeriod   = Math.log(p.periodSec)   + p.periodVar   * rnd.nextGaussian();
        this.lnYawAmp   = Math.log(p.yawAmpDeg)   + p.yawAmpVar   * rnd.nextGaussian();
        this.lnPitchAmp = Math.log(p.pitchAmpDeg) + p.pitchAmpVar * rnd.nextGaussian();
        Arrays.fill(lastScheduled, Double.NEGATIVE_INFINITY);
        Arrays.fill(lastDown, Double.NEGATIVE_INFINITY);

        // Start in a consistent key state for the starting phase (nominal windows).
        double ph = absPhase;
        keyA = ph >= H2_MEAN || ph < H1_MEAN;
        keyD = ph >= H1_MEAN + 4 && ph < H2_MEAN;
        keyW = ph >= H2_MEAN - 40 || ph < H1_MEAN - 20;
        ensureGenerated();
        fireEventsUpTo(absPhase);   // drop cycle-0 events that are already in the past
        evaluate();
    }

    public Params params() { return p; }

    /** Advances the model by one step (the macro calls this once per 50 ms tick). */
    public void step(double dtSec) {
        // Memory constants are per step and tuned for the 20 Hz client tick.
        double thetaP = 0.10;   // period: ~0.5 s memory
        double thetaA = 0.04;   // amplitudes: ~1.25 s memory
        lnPeriod   = Humanizer.ouStep(rnd, lnPeriod,   Math.log(p.periodSec), thetaP, p.periodVar);
        lnYawAmp   = Humanizer.ouStep(rnd, lnYawAmp,   Math.log(p.yawAmpDeg)   - 0.5 * p.yawAmpVar * p.yawAmpVar,     thetaA, p.yawAmpVar);
        lnPitchAmp = Humanizer.ouStep(rnd, lnPitchAmp, Math.log(p.pitchAmpDeg) - 0.5 * p.pitchAmpVar * p.pitchAmpVar, thetaA, p.pitchAmpVar);

        absPhase += 360.0 * dtSec / Math.exp(lnPeriod);
        ensureGenerated();
        fireEventsUpTo(absPhase);
        if (absPhase > REBASE_DEG) rebase();
        evaluate();
    }

    /** Schedules every cycle up to one full cycle ahead of the current phase. */
    private void ensureGenerated() {
        long needed = (long) Math.floor(absPhase / 360.0) + 1;
        while (generatedThrough < needed) generateCycle(++generatedThrough);
    }

    /**
     * Draws one cycle's events. Phases are NOT wrapped: an edge that jitters past the cycle
     * boundary simply lands in the neighbouring cycle's time span, so no event is ever lost
     * or reordered (that was the bug in the first version of this model).
     */
    private void generateCycle(long k) {
        double origin = 360.0 * k;
        double degPerMs = 360.0 / (Math.exp(lnPeriod) * 1000.0);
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
            phase = Math.min(phase, lastDown[key] + MAX_PRESS_DEG[key]);   // cap a runaway press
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
