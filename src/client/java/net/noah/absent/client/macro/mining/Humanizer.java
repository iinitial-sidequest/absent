package net.noah.absent.client.macro.mining;

import java.util.Random;

/** Small statistics helpers for human-like timing. No Minecraft dependencies (unit-testable). */
public final class Humanizer {

    private Humanizer() {}

    /** z-score of the 90th percentile of a standard normal. */
    private static final double Z90 = 1.2815515655446004;

    /**
     * Log-normal sample described the way the recording was summarised: a median plus
     * the 10th/90th percentiles. Human reaction times are right-skewed, so this fits better
     * than a uniform range.
     */
    public static double logNormal(Random r, double median, double p10, double p90) {
        double sigma = Math.log(Math.max(p90, 1e-6) / Math.max(p10, 1e-6)) / (2.0 * Z90);
        return median * Math.exp(sigma * r.nextGaussian());
    }

    /** Same, taking the median as the geometric mean of p10/p90 (symmetric in log space). */
    public static double logNormal(Random r, double p10, double p90) {
        return logNormal(r, Math.sqrt(Math.max(p10, 1e-6) * Math.max(p90, 1e-6)), p10, p90);
    }

    /** Angle in degrees drawn from a wrapped normal around {@code meanDeg}, result in [0, 360). */
    public static double wrappedNormalDeg(Random r, double meanDeg, double sigmaDeg) {
        double a = (meanDeg + sigmaDeg * r.nextGaussian()) % 360.0;
        return a < 0 ? a + 360.0 : a;
    }

    /**
     * One step of an Ornstein-Uhlenbeck process: pulls {@code x} toward {@code mean} by
     * {@code theta} per step while keeping a stationary standard deviation of {@code std}.
     */
    public static double ouStep(Random r, double x, double mean, double theta, double std) {
        double sigma = std * Math.sqrt(theta * (2.0 - theta));
        return x + theta * (mean - x) + sigma * r.nextGaussian();
    }

    /**
     * Draws from a distribution described by a table of measured quantiles (inverse-transform
     * sampling with linear interpolation). {@code probs} must start at 0, end at 1 and increase.
     * Used where the real data has a tight core plus a long late tail that no simple curve fits.
     */
    public static double fromQuantiles(Random r, double[] probs, double[] values) {
        double u = r.nextDouble();
        int i = 1;
        while (i < probs.length - 1 && u > probs[i]) i++;
        double span = probs[i] - probs[i - 1];
        double f = span <= 0 ? 0 : (u - probs[i - 1]) / span;
        return values[i - 1] + f * (values[i] - values[i - 1]);
    }

    public static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
