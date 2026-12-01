package net.noah.absent.client.macro.mining;

/**
 * Rotation maths using Minecraft's conventions (yaw 0 = +Z/south, increasing clockwise
 * seen from above; pitch positive = looking down). Mirrors Entity#lookAt and
 * Entity#calculateViewVector from 26.2. No Minecraft dependencies (unit-testable).
 */
public final class AimMath {

    private AimMath() {}

    /** Yaw (degrees) that faces the horizontal offset (dx, dz). */
    public static double yawTo(double dx, double dz) {
        return Math.toDegrees(Math.atan2(dz, dx)) - 90.0;
    }

    /** Pitch (degrees, down positive) that faces the offset (dx, dy, dz). */
    public static double pitchTo(double dx, double dy, double dz) {
        return -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
    }

    /** Unit view vector for a yaw/pitch pair: (-sin(yaw)cos(p), -sin(p), cos(yaw)cos(p)). */
    public static double[] forward(double yawDeg, double pitchDeg) {
        double y = Math.toRadians(-yawDeg), p = Math.toRadians(pitchDeg);
        return new double[]{Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p)};
    }

    /** Wraps an angle difference into [-180, 180). */
    public static double wrap(double deg) {
        double d = (deg + 180.0) % 360.0;
        if (d < 0) d += 360.0;
        return d - 180.0;
    }

    /** Angular distance (degrees) between two yaw/pitch poses, treated as a flat offset. */
    public static double poseDistance(double yaw1, double pitch1, double yaw2, double pitch2) {
        return Math.hypot(wrap(yaw2 - yaw1), pitch2 - pitch1);
    }

    /** Degrees turned by ONE mouse count at the given sensitivity option (0..1). */
    public static double mouseStepDeg(double sensitivityOption) {
        double ss = sensitivityOption * 0.6 + 0.2;
        return ss * ss * ss * 8.0 * 0.15;
    }

    /** Snaps an angular change to a whole number of mouse counts, as a real mouse produces. */
    public static double quantize(double deltaDeg, double stepDeg) {
        if (stepDeg <= 0) return deltaDeg;
        return Math.rint(deltaDeg / stepDeg) * stepDeg;
    }

    /** Offsets {@code pos} along a direction: used to build the lane's forward/right vectors. */
    public static double[] laneForward(double yawDeg) {
        double y = Math.toRadians(yawDeg);
        return new double[]{-Math.sin(y), Math.cos(y)};
    }

    /** Right-hand side of the lane when facing {@code yawDeg} (facing south => west). */
    public static double[] laneRight(double yawDeg) {
        double y = Math.toRadians(yawDeg);
        return new double[]{-Math.cos(y), -Math.sin(y)};
    }
}
