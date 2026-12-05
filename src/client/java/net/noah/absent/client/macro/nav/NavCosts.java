package net.noah.absent.client.macro.nav;

/**
 * Movement costs, in game ticks, taken from Baritone's ActionCosts (the same numbers Azalea uses):
 * walking is 4.317 blocks/s, sprinting 5.612 blocks/s, falling follows vanilla gravity.
 */
public final class NavCosts {
    private NavCosts() {}

    public static final double WALK = 20.0 / 4.317;                 // 4.633 ticks per block
    public static final double SPRINT = 20.0 / 5.612;               // 3.564
    public static final double WALK_OFF = WALK * 0.8;               // stepping off an edge
    public static final double JUMP_PENALTY = 2.0;
    public static final double CENTER_AFTER_FALL = WALK - WALK_OFF;
    public static final double JUMP_ONE = 3.163;                    // ticks to jump up one block
    /** Ticks to fall 1, 2, 3 blocks (index = blocks). */
    public static final double[] FALL = {0, 5.614727, 7.7880826, 9.468678};

    /** Ticks to fall {@code n} blocks; beyond the table each extra block costs about 1.7 ticks. */
    public static double fall(int n) {
        return n < FALL.length ? FALL[n] : FALL[FALL.length - 1] + (n - (FALL.length - 1)) * 1.7;
    }

    /** Time to dig through one block, plus Baritone's tie-breaker so it prefers not to dig when it can walk. */
    public static final double BREAK = 4.0;      // the player breaks ore and stone in 0.05-0.15 s (1-3 ticks)
    public static final double BREAK_PENALTY = 2.0;

    /** Baritone's heuristic scale: ticks per block of straight-line distance. */
    public static final double HEURISTIC = 3.563;

    /** Extra price on sprint-jumps so walking round a gap wins when it is about as cheap. */
    public static final double PARKOUR_RISK_1 = 1.0;
    public static final double PARKOUR_RISK_2 = 4.0;

    public static final double INF = Double.POSITIVE_INFINITY;
}