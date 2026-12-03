package net.noah.absent.client.macro.mining;

import java.util.Random;

/**
 * Decides WHEN to stop digging, click chests, and resume, using the timings measured from a
 * recorded session. It knows nothing about Minecraft: the macro feeds it what it can see each tick
 * and acts on its answers, which keeps the timing logic unit-testable.
 *
 * The player only stops digging AFTER "You uncovered a treasure chest!" (in the recording, 92% of attack
 * releases follow that message within 3 s), so a chest merely being in view never makes this leave DIG:
 * only an announcement does ({@link Config#fallbackSeenMs} can re-enable the old sighting trigger).
 *
 * Measured behaviour, all in milliseconds:
 *   chest message -> attack released      median 480   (p10 400, p90 970)   [lone chest, Forward method]
 *   attack released -> first right-click  median 162   (p10  86, p90 329)
 *   gap to the next chest's click         median 434   (p10 239, p90 1268)
 *   right-click held                      median 117   (p10  99, p90 139)
 *   last click -> attack pressed again    median 240   (p10 147, p90 503)
 * W/A/D are released with attack and return ~0.1 s after the last click ({@link #wantMove()}).
 * Exactly one click per chest; a click is confirmed ~90 ms later by "CHEST LOCKPICKED".
 *
 * Times are plain milliseconds from any monotonic clock the caller chooses.
 */
public final class LootSequencer {

    public enum Phase { DIG, LOOT }

    /** Timing ranges as (p10, p90) pairs, in ms. The macro maps its settings sliders onto these. */
    public static final class Config {
        public double reactP10 = 400,  reactP90 = 950;     // message -> release attack
        public double reactMedian = 480;                   // recorded median for a lone chest (skewed: p10 400, p90 970)
        public double clickP10 = 90,   clickP90 = 330;     // release -> first click
        public double resumeP10 = 147, resumeP90 = 503;    // last click -> attack again (median 240)
        public double resumeMedian = 240;
        public double gapMedian = 434, gapP10 = 239, gapP90 = 1268;  // click -> next chest's click
        public double holdP10 = 99,    holdP90 = 139;      // right-click hold
        public double lootTimeoutMs = 4500;                // never stay in LOOT longer than this
        /** Sighting-only trigger (no message): react after this many ms. Negative = disabled (default). */
        public double fallbackSeenMs = -1;
        public double retryAfterMs = 900;                  // un-confirmed click: allow another try
    }

    private final Config cfg;
    private final Random rnd;

    private Phase phase = Phase.DIG;
    private long triggerAt = -1;          // when to leave DIG for LOOT (after a message / chest sighting)
    private long chestSeenSince = -1;
    private long lootStart;
    private long nextClickAt;
    private long useUntil = -1;           // right-click held until this time
    private long emptySince = -1;
    private double resumeDelay;
    private long cooldownUntil = -1;      // after a timeout: ignore chest sightings briefly

    // outputs for the current tick
    private boolean attack = true;
    private boolean use = false;
    private boolean clickedThisTick = false;

    // stats
    private int announced, looted, clicks, timeouts, missed;

    public LootSequencer(Config config, Random random) {
        this.cfg = config;
        this.rnd = random;
    }

    // ── events from the game ───────────────────────────────────────────────────────────────

    /** "You uncovered a treasure chest!" arrived. */
    public void onChestAnnounced(long now) {
        announced++;
        if (phase == Phase.DIG) {
            if (triggerAt < 0) triggerAt = now + (long) logNormalMedian(cfg.reactMedian, cfg.reactP10, cfg.reactP90);
        } else {
            emptySince = -1;              // more chests are coming: stay in LOOT
        }
    }

    /** "CHEST LOCKPICKED" arrived: the last click worked. */
    public void onLockpicked(long now) {
        looted++;
    }

    // ── per-tick update ────────────────────────────────────────────────────────────────────

    /**
     * @param chestsAvailable chests that can still be clicked (announced, in reach, line of sight, not already done)
     * @param crosshairOnChest the game's own crosshair is currently on one of those chests
     */
    public void update(long now, int chestsAvailable, boolean crosshairOnChest) {
        clickedThisTick = false;

        if (phase == Phase.DIG) {
            attack = true;
            use = false;

            // Optional: a chest we never heard announced. Off by default so the dig only stops after the message.
            if (cfg.fallbackSeenMs >= 0) {
                if (chestsAvailable > 0 && now >= cooldownUntil) {
                    if (chestSeenSince < 0) chestSeenSince = now;
                    if (triggerAt < 0 && now - chestSeenSince >= cfg.fallbackSeenMs)
                        triggerAt = chestSeenSince + (long) sample(cfg.reactP10, cfg.reactP90);
                } else if (chestsAvailable == 0) {
                    chestSeenSince = -1;
                }
            }

            if (triggerAt >= 0 && now >= triggerAt) {
                if (chestsAvailable > 0) enterLoot(now);
                else if (now - triggerAt > 1500) { triggerAt = -1; missed++; }   // announced but nothing reachable: keep digging
            }
            return;
        }

        // ── LOOT ──────────────────────────────────────────────────────────────────────────
        attack = false;

        if (useUntil >= 0 && now >= useUntil) { use = false; useUntil = -1; }

        boolean canClick = !use && chestsAvailable > 0 && crosshairOnChest && now >= nextClickAt;
        if (canClick) {
            use = true;
            clickedThisTick = true;
            clicks++;
            useUntil = now + (long) sample(cfg.holdP10, cfg.holdP90);
            nextClickAt = now + (long) logNormalMedian(cfg.gapMedian, cfg.gapP10, cfg.gapP90);
            emptySince = -1;
        }

        if (chestsAvailable == 0 && !use) {
            if (emptySince < 0) {
                emptySince = now;
                resumeDelay = logNormalMedian(cfg.resumeMedian, cfg.resumeP10, cfg.resumeP90);
            }
            if (now - emptySince >= resumeDelay) exitLoot(now, false);
        } else if (chestsAvailable > 0) {
            emptySince = -1;
        }

        if (phase == Phase.LOOT && now - lootStart > cfg.lootTimeoutMs) exitLoot(now, true);
    }

    private void enterLoot(long now) {
        phase = Phase.LOOT;
        lootStart = now;
        triggerAt = -1;
        chestSeenSince = -1;
        emptySince = -1;
        use = false;
        useUntil = -1;
        attack = false;
        nextClickAt = now + (long) sample(cfg.clickP10, cfg.clickP90);
    }

    private void exitLoot(long now, boolean timedOut) {
        phase = Phase.DIG;
        attack = true;
        use = false;
        useUntil = -1;
        triggerAt = -1;
        chestSeenSince = -1;
        emptySince = -1;
        if (timedOut) { timeouts++; cooldownUntil = now + 800; }
    }

    /** Forget any pending loot (used on pause / resume). */
    public void reset() {
        phase = Phase.DIG;
        attack = true;
        use = false;
        useUntil = -1;
        triggerAt = chestSeenSince = emptySince = -1;
    }

    // ── sampling ───────────────────────────────────────────────────────────────────────────

    /**
     * The macro only acts on 50 ms ticks, so every delay is rounded UP to the next tick (about
     * 25 ms late on average). Taking that off each sample keeps the delays the recording's length.
     */
    private static final double TICK_LAG_COMP_MS = 25;

    private double sample(double p10, double p90) {
        return Math.max(0, Humanizer.logNormal(rnd, p10, p90) - TICK_LAG_COMP_MS);
    }

    private double logNormalMedian(double median, double p10, double p90) {
        return Math.max(0, Humanizer.logNormal(rnd, median, p10, p90) - TICK_LAG_COMP_MS);
    }

    // ── outputs ────────────────────────────────────────────────────────────────────────────

    public Phase phase()          { return phase; }
    public boolean wantAttack()   { return attack; }
    public boolean wantUse()      { return use; }

    /**
     * Whether the W / A / D keys may be held. In the recording they are let go when attack is released
     * and come back about 0.1 s after the last click, so the player barely moves while looting.
     */
    public boolean wantMove()     { return phase == Phase.DIG || emptySince >= 0; }
    public boolean clickedNow()   { return clickedThisTick; }
    public boolean looting()      { return phase == Phase.LOOT; }
    public int announcedCount()   { return announced; }
    public int lootedCount()      { return looted; }
    public int clickCount()       { return clicks; }
    public int timeoutCount()     { return timeouts; }
    public int missedCount()      { return missed; }
}