package net.noah.absent.client.macro;

import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.noah.absent.client.gui.widget.DoubleSliderWidget;
import net.noah.absent.client.gui.widget.DropdownWidget;
import net.noah.absent.client.gui.widget.SliderWidget;
import net.noah.absent.client.gui.widget.ToggleWidget;
import net.noah.absent.client.gui.widget.Widget;
import net.noah.absent.client.gui.widget.WidgetManager;
import net.noah.absent.client.macro.mining.AimMath;
import net.noah.absent.client.macro.mining.CameraFilter;
import net.noah.absent.client.macro.mining.Humanizer;
import net.noah.absent.client.macro.mining.LaneKeeper;
import net.noah.absent.client.macro.mining.LootSequencer;
import net.noah.absent.client.macro.mining.SweepModel;
import net.noah.absent.client.macro.nav.AStar;
import net.noah.absent.client.macro.nav.JumpProfile;
import net.noah.absent.client.macro.nav.NavWorld;
import net.noah.absent.client.macro.nav.PathExecutor;
import net.noah.absent.client.macro.nav.Unminable;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Gemstone-powder macro: digs a lane while sweeping the camera and moving, and loots the
 * treasure chests that pop out of the blocks, the way the recorded session does.
 *
 * Three jobs, all driven by measurements from a recording of the player:
 *
 *  DIG   Hold attack + sneak. One oscillator ({@link SweepModel}) drives the camera loop AND the
 *        W / A / D keys, so they stay phase-locked as they are for the human. Two methods: "Forward"
 *        (W held most of the time, short A/D taps; the default) and "Strafe" (A/D hand over each loop).
 *  LANE  An invisible line is fixed at the start position and heading. {@link LaneKeeper} steers the
 *        view toward a point ahead on that line and nudges the A/D taps, so the dig stays within about
 *        a block of it.
 *  LOOT  Digging only stops AFTER "You uncovered a treasure chest!" arrives. Only chests that appeared
 *        around that message are clicked (leftover or unrelated chests are ignored). {@link LootSequencer}
 *        decides when to stop attacking, when to click, and when to resume; the click is only sent while
 *        the game's own crosshair is on the chest. Exactly one click per chest.
 *
 * The camera is moved in whole "mouse counts" (the same discrete steps a real mouse produces at
 * the player's sensitivity) and mirrors how {@code Entity#turn} updates the previous-rotation
 * fields, so the view responds immediately.
 *
 * Safety: stops on damage, on being stuck, on a world change, when the Y level changes, or when
 * the optional lane length is reached. Opening any screen (e.g. chat) holds inputs released.
 */
public class Mining implements Macro {

    public static final String MACRO_NAME = "Gemstone Powder";

    private static Mining active;
    public static Mining getActive() { return active; }

    // ── Constants ─────────────────────────────────────────────────────────────

    private static final double TICK_SEC = 0.05;

    /**
     * Spring time constants (s) for the camera. Locking onto a chest is a quick snap: about 0.17 s to settle,
     * and the first click goes out ~0.16 s after attack is released (as in the recording). Going back to the
     * sweep after a click is just as quick (the recording's sweep resumes ~0.1 s after the click).
     */
    /** Strafe method: the recording travels about 4.4 degrees to the right of where the view points, so aim that far left. */
    private static final double STRAFE_VIEW_PRIOR = -4.4;
    private static final double PITCH_CENTER = -3.0;      // degrees; the sweep is centred slightly above level
    private static final double AIM_TAU = 0.035;
    private static final double RETURN_TAU = 0.05;
    private static final double START_TAU = 0.12;
    /**
     * Spring time constant (s) while simply following the sweep. Small, because the sweep is already smooth;
     * the spring only rounds off the corners where one tick's target hands over to the next.
     */
    private static final double SWEEP_TAU = 0.03;
    /**
     * The camera lags its goal by one tick of interpolation plus about two spring time constants. The sweep
     * is sampled this far ahead so the view still lines up with the A/D/W key phase.
     */
    private static final double SWEEP_LEAD_SEC = CameraFilter.TICK_SEC + 2 * SWEEP_TAU;
    /** While locked on a chest the sweep keeps a small residual wobble (fraction of its amplitude). */

    private static final long CLICK_RETRY_MS = 900;
    private static final long LOOTED_EXCLUDE_MS = 5000;

    /** A chest counts as "announced" if it first appeared within this long of a chest message (either side). */
    private static final long FRESH_MS = 1500;

    // Measured sweep shapes (see SweepModel).
    private static final double FWD_YAW = 22.0, FWD_PITCH = 12.0, FWD_PERIOD_MS = 550.0, FWD_LEAD = 79.0;
    // Strafe sweep re-measured in the 2026-12-04 Player recording (38 windows): yaw 34.6 deg, pitch 16.5 deg, cycle 0.89 s
    // (the earlier 24.8 / 13.0 dug a 3.2-block tunnel where the player digs 5.5).
    private static final double STR_YAW = 34.6, STR_PITCH = 16.5, STR_PERIOD_MS = 866.0, STR_LEAD = 76.0;

    // ── Settings (looked up on start) ─────────────────────────────────────────

    private ToggleWidget       w_stopHurt, w_stopStuck, w_snapCardinal, w_alertSound, w_mouseStep;
    private SliderWidget       w_stuckSec, w_maxYChange, w_laneLength, w_spacing, w_zoneSize;
    private ToggleWidget       w_serpentine, w_wholeHollows;
    private DropdownWidget     w_stepSide;
    private DoubleSliderWidget w_reaction, w_clickDelay;
    private DropdownWidget     w_method;
    private ToggleWidget       w_avoid, w_clear, w_jump;
    private SliderWidget       w_detour;

    // ── Runtime state ─────────────────────────────────────────────────────────

    private final Random rnd = new Random();
    private SweepModel sweep;
    private final SweepModel.Params sweepParams = new SweepModel.Params();
    private LootSequencer loot;
    private final LootSequencer.Config lootCfg = new LootSequencer.Config();

    private boolean paused;
    private boolean screenHold;
    private long screenHoldSince;

    private ClientLevel startLevel;
    private double startX, startY, startZ;
    private double laneYaw;

    // serpentine lanes: dig a lane, a short connector sideways, then the next lane the other way
    private static final double HOLLOWS_MIN = 202, HOLLOWS_MAX = 824;   // the Crystal Hollows span 624 blocks in x and z
    private boolean serpentine;
    private int segment;                       // 0 = lane, 1 = connector to the next lane
    private int laneDir = 1;                   // +1 along the first heading, -1 back
    private int lanesDone;
    private double yaw0, sx0, sz0, f0x, f0z, s0x, s0z;
    private double uLo, uHi, vHi, segLen, laneU0;
    private final LaneKeeper laneKeeper = new LaneKeeper();
    private final ArrayDeque<double[]> laneTrack = new ArrayDeque<>();
    private long lastSteerAt;
    private double pitchDrift;

    // route planning and obstacle clearing
    private final PathPlanner planner = new PathPlanner();
    private BlockPos clearBlock;
    private long clearSince, clearCooldownUntil;
    private int clearFails;
    private final ArrayDeque<double[]> recentPos = new ArrayDeque<>();

    // drop handling: stand up, stop digging, look where we are going, then look back at the lane
    /** The route being walked (null while digging). Planned by {@link AStar}, walked by {@link PathExecutor}. */
    private PathExecutor exec;
    private int navReplans;
    private long navTriggerAt = -1, navResumeAt = -1;
    /** How far along the lane (blocks) a route aims, so it comes back to the lane after the trouble. */
    private static final double NAV_GOAL_AHEAD = 6.0;
    /**
     * Goals tried in turn, nearest first. Structures here are often wider than 10 blocks (the recorded detours
     * walk about 34 blocks to make 23), so a goal that sits inside one must not end the search.
     */
    private static final double[] NAV_GOAL_LADDER = {NAV_GOAL_AHEAD, 10.0, 18.0, 28.0};
    /** How far back along the lane a route may go to get round something (backtracking), and how far to the side. */
    private static final double NAV_BACKTRACK = 12.0;
    private static final int NAV_MIN_LATERAL = 14;
    /** Attacking one block this long without it breaking means it will not break here (ore and stone take 0.05-0.15 s). */
    private static final long STALL_MS = 200;
    private BlockPos stallPos;
    private net.minecraft.world.level.block.Block stallBlock;
    private long stallSince;
    /** The recording drops 3-8 blocks into pits and climbs back to the working level; plan within this range. */
    private static final int NAV_DEPTH = 12;
    /** Off the working level this long (s) without getting back is a real failure. */
    private static final long OFF_LEVEL_FAIL_MS = 25_000;
    /** More than this far below the working level is not a pit but a different place (warp, void). */
    private static final double OFF_LEVEL_MAX_DROP = 30;
    /** Damage this soon after being in the air is the fall, not a mob. */
    private static final long FALL_HURT_GRACE_MS = 2000;

    // Aspect of the End hop over a gap: how the recording crosses open space along the lane (about 8 blocks).
    private static final int HOP_MAX = 8, HOP_MIN = 3;
    private static final long HOP_AIM_TIMEOUT_MS = 1500, HOP_COOLDOWN_MS = 30_000;
    private int hopPhase;                 // 0 none, 1 aiming, 2 fired
    private int hopSlot, hopPrevSlot;
    private long hopPhaseAt, hopDisabledUntil;
    private double hopFromX, hopFromZ;
    private double hopYaw, hopPitch;
    private long lastAirMs, offLevelSince;
    /** After getting past an obstacle: until then, steer hard back onto the lane line instead of drifting slowly. */
    private long recoverUntil;
    private static final long RECOVER_MS = 8000;
    private static final double RECOVER_LOOKAHEAD = 3.0, RECOVER_MAX_STEER = 40.0;

    private long t0Nanos;
    private long tickNo;
    private long pausedAtNanos;
    private long pausedTotalNanos;

    private int smoothTicks;
    private double smoothTau = START_TAU;

    /** Per-frame camera follower; the tick sets its target, {@link #frame()} moves the view. */
    private final CameraFilter camera = new CameraFilter();
    private long lastFrameNanos;

    // chest handling
    private BlockPos targetChest;
    private Vec3 aimOffset;          // set whenever a target is chosen
    private Vec3 aimPoint;           // the spot on the chest the view is on
    private long aimPickedAt;
    private final Map<Long, Long> excludedUntil = new HashMap<>();
    /** When each chest block was first noticed (ms on the macro clock). */
    private final Map<Long, Long> chestFirstSeen = new HashMap<>();
    /** Recent "You uncovered a treasure chest!" times (ms on the macro clock). */
    private final ArrayDeque<Long> announceTimes = new ArrayDeque<>();
    private long lastClickKey = Long.MIN_VALUE;
    /** Announced chests that were seen but not opened yet (key -> time noticed). Recalled when out of reach. */
    private final Map<Long, Long> pendingChests = new HashMap<>();
    private final Map<Long, Integer> recallTries = new HashMap<>();
    private long recallTarget = Long.MIN_VALUE;      // chest the current route is heading for
    private long recallCooldownUntil;
    private static final long PENDING_TTL_MS = 45_000;
    private static final double RECALL_RANGE = 14.0;
    private static final int RECALL_MAX_TRIES = 2;
    private List<BlockPos> chestsNow = new ArrayList<>(4);

    // stuck detection
    private final ArrayDeque<double[]> posHistory = new ArrayDeque<>();

    // stats
    private int chestsLooted;
    private boolean finished;

    // ── Macro lifecycle ───────────────────────────────────────────────────────

    @Override
    public void start(String name) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) {
            MacroManager.stop();
            return;
        }
        bindWidgets();
        active = this;
        finished = false;
        paused = false;
        screenHold = false;

        startLevel = mc.level;
        startX = p.getX();
        startY = p.getY();
        startZ = p.getZ();
        double yaw = p.getYRot();
        laneYaw = readToggle(w_snapCardinal, true) ? Math.rint(yaw / 90.0) * 90.0 : yaw;
        setupSerpentine(p);
        laneKeeper.reset();
        pitchDrift = 0;
        planner.reset();
        exec = null;
        navReplans = 0;
        navTriggerAt = navResumeAt = -1;
        hopPhase = 0;
        hopDisabledUntil = 0;
        recoverUntil = 0;
        lastAirMs = 0;
        offLevelSince = -1;
        clearBlock = null;
        clearCooldownUntil = 0;
        clearFails = 0;
        recentPos.clear();

        sweep = null;                      // lets applySettings() re-read the Method dropdown for this run
        applySettings();
        laneKeeper.reset();                // again, now that the method's starting offset is known
        sweep = new SweepModel(sweepParams, rnd);
        loot = new LootSequencer(lootCfg, rnd);

        targetChest = null;
        excludedUntil.clear();
        chestFirstSeen.clear();
        announceTimes.clear();
        pendingChests.clear();
        recallTries.clear();
        recallTarget = Long.MIN_VALUE;
        recallCooldownUntil = 0;
        lastClickKey = Long.MIN_VALUE;
        posHistory.clear();
        chestsLooted = 0;

        t0Nanos = System.nanoTime();
        pausedTotalNanos = 0;
        tickNo = 0;
        smoothTicks = 10;
        smoothTau = START_TAU;
        camera.reset();
        lastFrameNanos = 0;

        say("Started (" + (sweepParams.forward ? "Forward" : "Strafe") + " method). Lane heading "
                + String.format("%.0f", AimMath.wrap(laneYaw)) + " deg.", ChatFormatting.GREEN);
    }

    @Override
    public void stop() {
        cancelHop();
        releaseAllKeys();
        if (active == this) active = null;
        if (!finished) {
            finished = true;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && loot != null) {
                say(String.format("Stopped after %s: %d chests looted (%.0f / hour).",
                        formatDuration(getElapsedMs()), chestsLooted, getChestsPerHour()), ChatFormatting.GRAY);
            }
        }
    }

    @Override
    public void pause() {
        paused = true;
        pausedAtNanos = System.nanoTime();
        releaseAllKeys();
    }

    @Override
    public void unpause() {
        if (!paused) return;
        paused = false;
        pausedTotalNanos += System.nanoTime() - pausedAtNanos;
        resumeFresh();
    }

    /** Drops any half-finished loot / stuck history after an interruption. */
    private void resumeFresh() {
        camera.reset();
        lastFrameNanos = 0;
        if (loot != null) loot.reset();
        targetChest = null;
        exec = null;
        cancelHop();
        navTriggerAt = navResumeAt = -1;
        clearBlock = null;
        recentPos.clear();
        posHistory.clear();
        announceTimes.clear();
        chestFirstSeen.clear();
        pendingChests.clear();
        recallTarget = Long.MIN_VALUE;
        smoothTicks = 8;
        smoothTau = START_TAU;
    }

    // ── Per-tick ──────────────────────────────────────────────────────────────

    @Override
    public void tick() {
        if (paused || finished) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        ClientLevel lv = mc.level;
        if (p == null || lv == null) { fail("Lost the player or world."); return; }
        if (lv != startLevel)        { fail("The world changed (warp or server hop)."); return; }

        // Any open screen (chat, inventory, ...): hold still and forget stale timers.
        if (mc.gui.screen() != null) {
            if (!screenHold) { screenHold = true; screenHoldSince = System.nanoTime(); releaseAllKeys(); }
            return;
        }
        if (screenHold) {
            screenHold = false;
            if (System.nanoTime() - screenHoldSince > 400_000_000L) resumeFresh();
        }

        tickNo++;
        long now = nowMs();

        if (!checkFailsafes(p, now)) return;

        applySettings();

        // ── Camera targets ───────────────────────────────────────────────────
        // Lane: where the invisible line is relative to us decides the view's centre heading.
        // Soft lane planning (a small lateral offset away from hazards) and detecting trouble ahead.
        if (readToggle(w_avoid, true)) {
            planner.update(lv, p, startX, startZ, laneYaw, (int) readSlider(w_detour, 3));
        } else {
            planner.reset();
        }

        // ── Trouble ahead (a drop, a gap, lava, bedrock): stop digging and path-find round it ──
        boolean trouble = readToggle(w_avoid, true) && planner.troubleAhead();
        // Fell below the working level (a pit, a cave, a walked-off edge): get back up to it, like the recording does.
        boolean belowLevel = p.onGround() && startY - p.getY() >= 1.5;

        // Chests come first: scan every tick (also while routing), and loot one that is in reach before anything else.
        List<BlockPos> chests = findChests(p, lv, now);
        chestsNow = chests;
        boolean lootBusy = !chests.isEmpty() || loot.looting();
        if (lootBusy && exec != null && hopPhase == 0 && p.onGround()) {
            stopRoute(mc);                       // a chest is within reach: drop the detour and open it
            recallTarget = Long.MIN_VALUE;
        }
        if (hopPhase != 0) { runHop(p, lv, mc, now); return; }
        if (exec == null && !lootBusy && now >= recallCooldownUntil) startRecall(p, lv, now);   // back for a missed chest
        if (exec == null && !lootBusy) {
            if (trouble || belowLevel) {
                if (navTriggerAt < 0) navTriggerAt = now + 150 + rnd.nextInt(200);   // a human takes a moment to react
                else if (now >= navTriggerAt) {
                    navTriggerAt = -1; navReplans = 0;
                    if (trouble && !belowLevel && startHop(p, lv, now)) return;
                    if (!startRoute(p, lv, now)) return;
                }
            } else {
                navTriggerAt = -1;
            }
        }
        if (exec != null) { walkRoute(p, lv, mc, now, (trouble || belowLevel) && recallTarget == Long.MIN_VALUE); return; }
        if (now < navResumeAt) { refocus(p, mc); return; }
        camera.setHuman(loot.looting() && targetChest != null);   // looking at a chest moves like a hand; digging keeps the tight spring

        double steer = steerLane(p, now);
        sweep.step(TICK_SEC);

        double yawC   = laneYaw + steer;
        double pitchC = Humanizer.clamp(PITCH_CENTER + pitchDrift, -40, 25);
        // The camera runs a little behind its goal (see SWEEP_LEAD_SEC), so aim at where the sweep will be, and
        // boost it slightly to cancel the spring's amplitude loss so the on-screen swing equals the setting.
        double comp = ampCompensation(sweep.periodSec());
        double sweepYaw   = yawC + comp * sweep.yawOffsetAhead(SWEEP_LEAD_SEC);
        double sweepPitch = pitchC + comp * sweep.pitchOffsetAhead(SWEEP_LEAD_SEC);

        // ── Chests ───────────────────────────────────────────────────────────
        pickTarget(p, chests);
        boolean onChest = crosshairOnChest(mc, lv, chests);
        loot.update(now, chests.size(), onChest);

        if (loot.clickedNow() && targetChest != null) {
            lastClickKey = targetChest.asLong();
            excludedUntil.put(lastClickKey, now + CLICK_RETRY_MS);
            targetChest = null;      // choose the next chest afresh
        }

        // ── Camera ───────────────────────────────────────────────────────────
        // ── Obstacles ────────────────────────────────────────────────────────
        BlockPos obstacle = findObstacle(p, lv, now, yawC, readToggle(w_clear, true) && !loot.looting());

        double desYaw = sweepYaw, desPitch = sweepPitch, tau = SWEEP_TAU;
        if (loot.looting() && targetChest != null) {
            Vec3 eye = p.getEyePosition();
            // Aim at a spot on the chest that the view can really see (a wall or another block in front of part of it
            // would leave the crosshair on the wrong block and the click would never go out). If the crosshair is
            // not on the chest after a moment, pick another spot instead of staring at the same one.
            if (aimPoint == null || (!onChest && !loot.wantUse() && now - aimPickedAt > 350)) {
                aimPoint = chooseAim(p, lv, targetChest);
                aimPickedAt = now;
            }
            Vec3 aim = aimPoint;
            double dx = aim.x - eye.x, dy = aim.y - eye.y, dz = aim.z - eye.z;
            desYaw   = AimMath.yawTo(dx, dz);
            desPitch = AimMath.pitchTo(dx, dy, dz);
            tau = AIM_TAU * (0.85 + 0.3 * rnd.nextDouble());
            smoothTicks = 5;                       // ~0.25 s of quick easing back onto the sweep afterwards
            smoothTau = RETURN_TAU;
        } else if (obstacle != null) {
            // Dig stalled on a block the sweep can't reach (usually at foot level): look straight at it.
            Vec3 eye = p.getEyePosition();
            Vec3 aim = Vec3.atCenterOf(obstacle);
            double dx = aim.x - eye.x, dy = aim.y - eye.y, dz = aim.z - eye.z;
            desYaw   = AimMath.yawTo(dx, dz);
            desPitch = AimMath.pitchTo(dx, dy, dz);
            tau = AIM_TAU * (0.85 + 0.3 * rnd.nextDouble());
            smoothTicks = 5;
            smoothTau = RETURN_TAU;
        } else if (smoothTicks > 0) {
            tau = smoothTau;
            smoothTicks--;
        }
        camera.setTarget(desYaw, desPitch, tau, System.nanoTime() * 1e-9, p.getYRot(), p.getXRot());

        // ── Keys ─────────────────────────────────────────────────────────────
        // While looting the player lets go of W/A/D together with attack and picks them up again ~0.1 s after
        // the last click (see LootSequencer#wantMove), so they barely move while snapping onto chests.
        Options o = mc.options;
        boolean move = loot.wantMove();
        boolean clearing = obstacle != null;                    // push straight at the block, no strafing
        boolean kW = move && (clearing || sweep.keyW()), kA = move && !clearing && sweep.keyA(), kD = move && !clearing && sweep.keyD();
        // Sneak the whole time, except right at a one or two block drop (often one the mining spread just made):
        // crouching refuses to step down, so the dig would stand there. Deeper drops and lava keep the crouch on.
        int drop = (kW || kA || kD) ? dropAhead(p, lv, kW, false, kA, kD) : 0;
        if (drop >= 1) releaseKey(o.keyShift); else holdKey(o.keyShift);
        setKey(o.keyUp,    kW);
        setKey(o.keyLeft,  kA);
        setKey(o.keyRight, kD);
        setKey(o.keyAttack, loot.wantAttack());
        setKey(o.keyUse,    loot.wantUse());
        trackStall(mc, lv, now, loot.wantAttack());
    }

    /**
     * Watches the block under the crosshair while attacking. If one block is attacked for {@link #STALL_MS}
     * without breaking it is remembered as undiggable ({@link Unminable}); the planner then treats it as a wall and
     * the macro goes round it instead of hammering at it. Blocks that do break count in their favour.
     */
    private void trackStall(Minecraft mc, ClientLevel lv, long now, boolean attacking) {
        if (stallPos != null && lv.getBlockState(stallPos).isAir()) {       // it broke
            if (stallBlock != null) Unminable.broke(stallBlock);
            stallPos = null;
        }
        if (!attacking || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            stallPos = null;
            return;
        }
        BlockPos pos = hit.getBlockPos();
        var st = lv.getBlockState(pos);
        if (st.isAir() || st.is(Blocks.CHEST) || Unminable.refused(pos, st)) { stallPos = null; return; }
        if (!pos.equals(stallPos)) {
            stallPos = pos.immutable();
            stallBlock = st.getBlock();
            stallSince = now;
        } else if (now - stallSince >= STALL_MS) {
            Unminable.strike(pos, st);
            stallPos = null;
            navTriggerAt = -1;                                              // re-plan right away round the new wall
        }
    }

    /** Gain the camera spring loses at the sweep frequency, as a boost factor (about 1.1 at 0.55 s). */
    private static double ampCompensation(double periodSec) {
        double wt = 2.0 * Math.PI / Math.max(0.2, periodSec) * SWEEP_TAU;
        return 1.0 + wt * wt;
    }

    // ── Routes round trouble ──────────────────────────────────────────────────

    /**
     * Plans a route from the player's block to a point {@link #NAV_GOAL_AHEAD} blocks further along the lane
     * (A* with Baritone's moves and costs, see {@link AStar}). Stops the macro if there is no way at all.
     *
     * @return false when the macro was stopped
     */
    private boolean startRoute(LocalPlayer p, ClientLevel lv, long now) {
        int sx = Mth.floor(p.getX()), sy = Mth.floor(p.getY() + 0.01), sz = Mth.floor(p.getZ());
        int goalY = Mth.floor(startY + 0.01);               // the level the dig works at
        double[] f = AimMath.laneForward(laneYaw), r = AimMath.laneRight(laneYaw);
        double along = (p.getX() - startX) * f[0] + (p.getZ() - startZ) * f[1];
        int maxLat = Math.max(NAV_MIN_LATERAL, (int) readSlider(w_detour, 3) * 3);
        NavWorld nav = new NavWorld(lv);                    // one cache for every attempt
        JumpProfile jp = JumpProfile.of(p);                 // Jump Boost: climbs higher, falls further
        AStar.Result res = null;
        for (double ahead : NAV_GOAL_LADDER) {
            final double goalAlong = along + ahead;
            int gx = Mth.floor(startX + f[0] * goalAlong), gz = Mth.floor(startZ + f[1] * goalAlong);
            AStar.Bounds bounds = (x, y, z) -> {
                double ax = (x + 0.5 - startX) * f[0] + (z + 0.5 - startZ) * f[1];
                double lat = (x + 0.5 - startX) * r[0] + (z + 0.5 - startZ) * r[1];
                return Math.abs(lat) <= maxLat && ax >= along - NAV_BACKTRACK && ax <= goalAlong + 4
                        && y >= Math.min(sy, goalY) - NAV_DEPTH && y <= Math.max(sy, goalY) + 3;
            };
            AStar.Result r2 = AStar.find(nav, sx, sy, sz, gx, gz, goalY, jp, readToggle(w_jump, true), bounds, 14000);
            if (r2 != null && r2.steps().size() >= 2 && (res == null || r2.complete())) res = r2;
            if (r2 != null && r2.complete()) break;
        }
        if (res == null) {
            fail("No way around the obstacle ahead.");
            return false;
        }
        exec = new PathExecutor(res.steps(), rnd, now);
        exec.laneYaw = laneYaw;                 // keep the view near the lane and strafe round the trouble
        return true;
    }

    /**
     * Walks the current route like a player: no digging along the lane, no crouching, the view on where we are
     * going (see {@link PathExecutor}). When the route ends it plans again if the trouble is still ahead,
     * otherwise the view goes back to the lane before digging resumes.
     */
    private void walkRoute(LocalPlayer p, ClientLevel lv, Minecraft mc, long now, boolean trouble) {
        Options o = mc.options;
        releaseKey(o.keyUse);

        PathExecutor.Status st = exec.tick(p, lv, now);
        if (st != PathExecutor.Status.RUNNING) {
            String why = exec.failReason;
            exec = null;
            releaseKey(o.keyUp);
            releaseKey(o.keyLeft);
            releaseKey(o.keyRight);
            releaseKey(o.keyDown);
            releaseKey(o.keySprint);
            releaseKey(o.keyJump);
            releaseKey(o.keyAttack);
            if (recallTarget != Long.MIN_VALUE) {          // a trip back for a chest: no replanning, never fatal
                if (st != PathExecutor.Status.DONE) pendingChests.remove(recallTarget);
                recallTarget = Long.MIN_VALUE;
                navResumeAt = now + 150 + rnd.nextInt(150);
                recoverUntil = now + RECOVER_MS;
                laneKeeper.reset();
                return;
            }
            if (st == PathExecutor.Status.DONE && !trouble) {
                navReplans = 0;
                navResumeAt = now + 250 + rnd.nextInt(200);        // look back at the target before digging
                recoverUntil = now + RECOVER_MS;                   // then dig back onto the lane
                laneKeeper.reset();
            } else if (navReplans < 4) {
                navReplans++;
                startRoute(p, lv, now);                            // trouble remains or the route was lost: plan again
            } else {
                fail("Could not get past the obstacle (" + (why.isEmpty() ? "route kept ending" : why) + ").");
            }
            return;
        }

        setKey(o.keyShift, exec.sneak);
        setKey(o.keyLeft, exec.left);
        setKey(o.keyRight, exec.right);
        setKey(o.keyDown, exec.back);
        setKey(o.keyUp, exec.forward);
        setKey(o.keySprint, exec.sprint);
        setKey(o.keyJump, exec.jump);
        setKey(o.keyAttack, exec.attack);
        edgeGuard(p, lv, mc);
        camera.setHuman(true);                  // human-style moves while walking round trouble
        camera.setTarget(exec.lookYaw, exec.lookPitch, exec.lookTau, System.nanoTime() * 1e-9, p.getYRot(), p.getXRot());
        smoothTicks = 6;
        smoothTau = RETURN_TAU * 1.5;
    }

    /** After a drop is behind us: crouch again and look back along the lane before digging resumes. */
    private void refocus(LocalPlayer p, Minecraft mc) {
        Options o = mc.options;
        holdKey(o.keyShift);
        releaseKey(o.keyAttack);
        releaseKey(o.keyUse);
        releaseKey(o.keyJump);
        releaseKey(o.keySprint);
        releaseKey(o.keyUp);
        releaseKey(o.keyLeft);
        releaseKey(o.keyRight);
        double pitchC = Humanizer.clamp(PITCH_CENTER, -40, 25);
        camera.setHuman(true);
        camera.setTarget(laneYaw, pitchC, RETURN_TAU * 1.5, System.nanoTime() * 1e-9, p.getYRot(), p.getXRot());
    }

    // ── Aspect of the End hop ─────────────────────────────────────────────────

    /** Hotbar slot holding an Aspect of the End, or -1. */
    private int findTeleportSlot(LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            var stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.getHoverName().getString().contains("Aspect of the End")) return i;
        }
        return -1;
    }

    /** Hotbar slot of the pickaxe (the recording digs from slot 0), so a hop can put it back in hand. */
    private int findPickSlot(LocalPlayer p) {
        var inv = p.getInventory();
        for (int i = 0; i < 9; i++) {
            var stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.getHoverName().getString().contains("Pickaxe")) return i;
        }
        return 0;
    }

    /**
     * When something the dig cannot cross lies ahead on the lane and the far side is within teleport range, the
     * recording crosses with the Aspect of the End (~8 blocks along the lane, not sneaking) and goes straight
     * back to digging. Looks for the farthest spot along the lane that can be stood on, with a clear line to it
     * and at least one block on the way that could not be walked.
     *
     * @return true when a hop was started
     */
    private boolean startHop(LocalPlayer p, ClientLevel lv, long now) {
        if (now < hopDisabledUntil) return false;
        int slot = findTeleportSlot(p);
        if (slot < 0) return false;

        NavWorld w = new NavWorld(lv);
        double[] f = AimMath.laneForward(laneYaw);
        int by = Mth.floor(p.getY() + 0.01);
        Vec3 eye = p.getEyePosition();
        for (int d = HOP_MAX; d >= HOP_MIN; d--) {
            int tx = Mth.floor(p.getX() + f[0] * d), tz = Mth.floor(p.getZ() + f[1] * d);
            for (int dyl = 0; dyl <= 1; dyl++) {
                int ty = by + dyl;
                if (!w.standable(tx, ty, tz)) continue;
                boolean gap = false;
                for (int k = 1; k < d && !gap; k++) {
                    int mx = Mth.floor(p.getX() + f[0] * k), mz = Mth.floor(p.getZ() + f[1] * k);
                    gap = !w.standable(mx, by, mz);
                }
                if (!gap) continue;
                Vec3 land = new Vec3(tx + 0.5, ty + 1.62, tz + 0.5);
                BlockHitResult hit = lv.clip(new ClipContext(eye, land, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
                if (hit.getType() != HitResult.Type.MISS) continue;
                hopSlot = slot;
                hopPrevSlot = findPickSlot(p);
                hopYaw = laneYaw;
                hopPitch = Humanizer.clamp(AimMath.pitchTo(land.x - eye.x, land.y - eye.y, land.z - eye.z), -15, 10);
                hopFromX = p.getX(); hopFromZ = p.getZ();
                hopPhase = 1;
                hopPhaseAt = now;
                p.getInventory().setSelectedSlot(slot);
                return true;
            }
        }
        return false;
    }

    private void runHop(LocalPlayer p, ClientLevel lv, Minecraft mc, long now) {
        Options o = mc.options;
        releaseKey(o.keyShift);                    // the recording teleports unsneaked
        releaseKey(o.keyAttack);
        releaseKey(o.keyUp);
        releaseKey(o.keyLeft);
        releaseKey(o.keyRight);
        releaseKey(o.keySprint);
        releaseKey(o.keyJump);
        camera.setHuman(true);
        camera.setTarget(hopYaw, hopPitch, AIM_TAU * 1.5, System.nanoTime() * 1e-9, p.getYRot(), p.getXRot());

        double moved = Math.hypot(p.getX() - hopFromX, p.getZ() - hopFromZ);
        if (hopPhase == 1) {
            double err = Math.hypot(AimMath.wrap(hopYaw - p.getYRot()), hopPitch - p.getXRot());
            if (err < 2.5 && now - hopPhaseAt > 200) {
                setKey(o.keyUse, true);
                hopPhase = 2;
                hopPhaseAt = now;
            } else if (now - hopPhaseAt > HOP_AIM_TIMEOUT_MS) {
                hopDisabledUntil = now + HOP_COOLDOWN_MS;
                cancelHop();
            }
        } else {
            if (now - hopPhaseAt >= 100) releaseKey(o.keyUse);       // one click
            if (moved > 2.0) {
                cancelHop();
                navResumeAt = now + 150 + rnd.nextInt(150);          // look back along the lane, then dig on
                recoverUntil = now + RECOVER_MS;
                laneKeeper.reset();
                smoothTicks = 5;
                smoothTau = RETURN_TAU;
            } else if (now - hopPhaseAt > 1200) {                    // nothing happened: use the walking route instead
                hopDisabledUntil = now + HOP_COOLDOWN_MS;
                cancelHop();
            }
        }
    }

    /** Puts the pickaxe back in hand and lets go of the use key. */
    private void cancelHop() {
        if (hopPhase == 0) return;
        hopPhase = 0;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.getInventory().setSelectedSlot(hopPrevSlot);
            releaseKey(mc.options.keyUse);
        }
    }

    // ── Obstacles ─────────────────────────────────────────────────────────────

    /** A solid block that can be broken (not bedrock, not a treasure chest). */
    private static boolean isMineable(ClientLevel lv, BlockPos pos) {
        var st = lv.getBlockState(pos);
        return !st.isAir() && !st.is(Blocks.CHEST)
                && !st.getCollisionShape(lv, pos).isEmpty()
                && st.getDestroySpeed(lv, pos) >= 0
                && !Unminable.refused(pos, st);
    }

    private static boolean isSolid(ClientLevel lv, BlockPos pos) {
        return !lv.getBlockState(pos).getCollisionShape(lv, pos).isEmpty();
    }

    /**
     * When the player has stopped making progress while digging, finds the solid block in front of them
     * (foot level first, then head level) and returns it so the camera can look straight at it and break it.
     * Gives up on a block after 2 s, and stops trying after three misses in a row (the stuck failsafe takes over).
     *
     * @param allowed false while looting, which has priority
     */
    private BlockPos findObstacle(LocalPlayer p, ClientLevel lv, long now, double headingYaw, boolean allowed) {
        recentPos.addLast(new double[]{p.getX(), p.getZ()});
        while (recentPos.size() > 4) recentPos.removeFirst();     // blocks break in 0.05-0.15 s: a stall of 0.2 s is already a stall
        if (!allowed) { clearBlock = null; return null; }

        if (clearBlock != null) {
            boolean solid = isSolid(lv, clearBlock);
            if (solid && now - clearSince <= 700) return clearBlock;
            if (solid) { clearFails++; Unminable.strike(clearBlock, lv.getBlockState(clearBlock)); }   // would not break: go round it
            else clearFails = 0;
            clearBlock = null;
            clearCooldownUntil = now + (solid ? 1500 : 150);
            return null;
        }
        if (now < clearCooldownUntil || clearFails >= 3 || recentPos.size() < 4) return null;

        double[] old = recentPos.peekFirst();
        if (Math.hypot(p.getX() - old[0], p.getZ() - old[1]) > 0.15) return null;   // still making progress (the mining spread clears the way itself)

        double[] f = AimMath.laneForward(headingYaw);
        BlockPos foot = BlockPos.containing(p.getX() + f[0] * 0.9, p.getY() + 0.1, p.getZ() + f[1] * 0.9);
        BlockPos pick = isMineable(lv, foot) ? foot : (isMineable(lv, foot.above()) ? foot.above() : null);
        if (pick != null) { clearBlock = pick; clearSince = now; }
        return clearBlock;
    }

    // ── Failsafes ─────────────────────────────────────────────────────────────

    /** @return false if the macro was stopped. */
    private boolean checkFailsafes(LocalPlayer p, long now) {
        if (!p.onGround()) lastAirMs = now;
        if (readToggle(w_stopHurt, true) && p.hurtTime > 0 && now - lastAirMs > FALL_HURT_GRACE_MS) {
            fail("You took damage.");
            return false;
        }
        // Drops into pits are part of the pattern. Only fail when the level is not recovered, or it is not a pit.
        double dy = p.getY() - startY;
        double maxY = readSlider(w_maxYChange, 4);
        if (dy < -OFF_LEVEL_MAX_DROP || (maxY > 0 && dy > maxY)) {
            fail("Your Y level changed by " + (int) Math.abs(dy) + " blocks.");
            return false;
        }
        if (Math.abs(dy) >= 1.5) {
            if (offLevelSince < 0) offLevelSince = now;
            else if (now - offLevelSince > OFF_LEVEL_FAIL_MS) { fail("Could not get back to the working level."); return false; }
        } else {
            offLevelSince = -1;
        }
        if (serpentine) {
            if (!advanceLane(p, nowMs())) return false;
        } else {
            double laneLen = readSlider(w_laneLength, 0);
            if (laneLen > 0) {
                double[] fwd = AimMath.laneForward(laneYaw);
                double along = (p.getX() - startX) * fwd[0] + (p.getZ() - startZ) * fwd[1];
                if (along >= laneLen) {
                    finish("Lane complete (" + (int) laneLen + " blocks).");
                    return false;
                }
            }
        }
        if (readToggle(w_stopStuck, true)) {
            int window = Math.max(40, (int) (readSlider(w_stuckSec, 8) * 20));
            posHistory.addLast(new double[]{p.getX(), p.getZ()});
            while (posHistory.size() > window + 1) posHistory.removeFirst();
            if (posHistory.size() > window) {
                double[] old = posHistory.peekFirst();
                if (Math.hypot(p.getX() - old[0], p.getZ() - old[1]) < 0.6) {
                    fail("Stuck: barely moved in " + (int) readSlider(w_stuckSec, 8) + " seconds.");
                    return false;
                }
            }
        }
        return true;
    }

    // ── Serpentine lanes ──────────────────────────────────────────────────────

    /**
     * Fixes the working area for this run. Lane coordinates: u runs along the first heading, v sideways toward
     * the side the lanes step to. Zone: a square of "Zone Size" blocks starting where the macro starts (a lane is
     * "Lane Length" long if set). Whole Hollows: the full 624 x 624 span of the Crystal Hollows instead.
     */
    private void setupSerpentine(LocalPlayer p) {
        serpentine = readToggle(w_serpentine, true);
        segment = 0; laneDir = 1; lanesDone = 0; laneU0 = 0;
        yaw0 = laneYaw; sx0 = p.getX(); sz0 = p.getZ();
        double[] f = AimMath.laneForward(yaw0), r = AimMath.laneRight(yaw0);
        f0x = f[0]; f0z = f[1];
        boolean left = w_stepSide != null && "Left".equals(w_stepSide.getCurrent());
        s0x = left ? -r[0] : r[0]; s0z = left ? -r[1] : r[1];
        double spacing = readSlider(w_spacing, 6.8);
        if (readToggle(w_wholeHollows, false)) {
            double[][] corners = {{HOLLOWS_MIN, HOLLOWS_MIN}, {HOLLOWS_MAX, HOLLOWS_MIN}, {HOLLOWS_MIN, HOLLOWS_MAX}, {HOLLOWS_MAX, HOLLOWS_MAX}};
            double uMin = 1e9, uMax = -1e9, vMin = 1e9, vMax = -1e9;
            for (double[] c : corners) {
                double u = (c[0] - sx0) * f0x + (c[1] - sz0) * f0z, v = (c[0] - sx0) * s0x + (c[1] - sz0) * s0z;
                uMin = Math.min(uMin, u); uMax = Math.max(uMax, u); vMin = Math.min(vMin, v); vMax = Math.max(vMax, v);
            }
            if (vMax < spacing * 1.5 && -vMin > vMax) { s0x = -s0x; s0z = -s0z; vMax = -vMin; }   // more room on the other side
            uLo = uMin; uHi = uMax; vHi = vMax;
        } else {
            double size = readSlider(w_zoneSize, 600);
            double len = readSlider(w_laneLength, 0);
            uLo = 0; uHi = len > 0 ? len : size; vHi = size;
        }
    }

    /**
     * Called every tick while digging. At the end of a lane: dig sideways one lane spacing, then turn round and
     * dig back the other way. Finishes when the next lane would fall outside the working area.
     */
    private boolean advanceLane(LocalPlayer p, long now) {
        double u = (p.getX() - sx0) * f0x + (p.getZ() - sz0) * f0z;
        double v = (p.getX() - sx0) * s0x + (p.getZ() - sz0) * s0z;
        double spacing = readSlider(w_spacing, 6.8);
        if (segment == 0) {
            boolean end = laneDir > 0 ? u >= uHi : u <= uLo;
            if (!end && Math.abs(u - laneU0) >= 20 && boundaryAhead(p)) {
                // the edge of the area (bedrock / barrier) is just ahead: this is where the lane ends. Remember it so the
                // next lanes end at the same place.
                if (laneDir > 0) uHi = Math.min(uHi, u); else uLo = Math.max(uLo, u);
                end = true;
            }
            if (!end || exec != null || hopPhase != 0 || loot.looting()) return true;
            if (v + spacing > vHi + 0.5) {
                finish("Area finished after " + (lanesDone + 1) + " lanes.");
                return false;
            }
            segment = 1;
            segLen = spacing * (0.96 + 0.08 * rnd.nextDouble());
            laneYaw = AimMath.yawTo(s0x, s0z);
            beginSegment(p, now);
        } else {
            double along = (p.getX() - startX) * s0x + (p.getZ() - startZ) * s0z;
            if (along < segLen || exec != null || hopPhase != 0 || loot.looting()) return true;
            segment = 0;
            laneU0 = (p.getX() - sx0) * f0x + (p.getZ() - sz0) * f0z;
            laneDir = -laneDir;
            lanesDone++;
            laneYaw = laneDir > 0 ? yaw0 : yaw0 + 180.0;
            beginSegment(p, now);
        }
        return true;
    }

    /** True when an unbreakable wall (bedrock, barrier) closes the tunnel two to five blocks ahead. */
    private boolean boundaryAhead(LocalPlayer p) {
        var level = p.level();
        double[] f = AimMath.laneForward(laneYaw), r = AimMath.laneRight(laneYaw);
        int y = Mth.floor(p.getY() + 0.01);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int k = 2; k <= 5; k++) {
            int walled = 0;
            for (int l = -1; l <= 1; l++) {
                int x = Mth.floor(p.getX() + f[0] * k + r[0] * l), z = Mth.floor(p.getZ() + f[1] * k + r[1] * l);
                boolean wall = false;
                for (int dy = 0; dy <= 1 && !wall; dy++) {
                    m.set(x, y + dy, z);
                    BlockState st = level.getBlockState(m);
                    wall = !st.isAir() && st.getDestroySpeed(level, m) < 0;
                }
                if (wall) walled++;
            }
            if (walled >= 2) return true;
        }
        return false;
    }

    private void beginSegment(LocalPlayer p, long now) {
        startX = p.getX();
        startZ = p.getZ();
        laneKeeper.reset();
        planner.reset();
        recoverUntil = 0;
        navTriggerAt = -1;
        navResumeAt = now + 250 + rnd.nextInt(300);          // look round to the new heading, then dig
    }

    private void fail(String reason) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            say("Stopped: " + reason, ChatFormatting.RED);
            if (readToggle(w_alertSound, true)) {
                mc.player.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1.0F, 0.8F);
            }
        }
        MacroManager.stop();
    }

    private void finish(String reason) {
        say(reason, ChatFormatting.GREEN);
        MacroManager.stop();
    }

    // ── Lane keeping ──────────────────────────────────────────────────────────

    /**
     * Returns the yaw steering offset that keeps the dig on its invisible lane line (see {@link LaneKeeper}:
     * the view aims at a point ahead on the line, and the strafe taps are nudged back toward it).
     * Also lets the pitch centre wander slowly.
     */
    private double steerLane(LocalPlayer p, long now) {
        double[] right = AimMath.laneRight(laneYaw);
        double cross = (p.getX() - startX) * right[0] + (p.getZ() - startZ) * right[1]
                - planner.offset();   // + = right of the planned line (the lane, or the detour around trouble)
        pitchDrift = Humanizer.ouStep(rnd, pitchDrift, 0, 0.005, 2.0);
        double[] fwdv = AimMath.laneForward(laneYaw);
        double along = (p.getX() - startX) * fwdv[0] + (p.getZ() - startZ) * fwdv[1];
        if (now - lastSteerAt > 300) laneTrack.clear();         // a gap (route, loot, turn): start measuring afresh
        lastSteerAt = now;
        laneTrack.addLast(new double[]{along, cross});
        while (laneTrack.size() > 81) laneTrack.pollFirst();
        double travel = Double.NaN;                              // where we really travel, relative to the lane, over ~4 s (several sweeps)
        if (laneTrack.size() > 80) {
            double[] o = laneTrack.peekFirst();
            if (along - o[0] > 5.0) travel = Math.toDegrees(Math.atan2(cross - o[1], along - o[0]));   // only while really moving
        }
        double steer = laneKeeper.step(cross, travel, rnd);
        // Just past an obstacle the player is usually off the lane. The gentle lane keeper (9 deg max) would take
        // dozens of blocks to rejoin it, so aim at a point close on the line, up to 40 deg, until back within ~0.6 blocks.
        if (now < recoverUntil) {
            if (Math.abs(cross) > 0.6) {
                steer = Humanizer.clamp(-Math.toDegrees(Math.atan2(cross, RECOVER_LOOKAHEAD)),
                        -RECOVER_MAX_STEER, RECOVER_MAX_STEER);
            } else {
                recoverUntil = 0;
            }
        }
        return steer;
    }

    /**
     * Looks half a block or so ahead in the direction the keys push. Returns 0 for solid ground, 1 or 2 for a drop of that
     * many blocks onto a safe floor, and -1 when any part of the player would be over something deeper or harmful.
     */
    private int dropAhead(LocalPlayer p, ClientLevel lv, boolean kf, boolean kb, boolean kl, boolean kr) {
        if (!p.onGround()) return 0;
        double fwd = (kf ? 1 : 0) - (kb ? 1 : 0), str = (kr ? 1 : 0) - (kl ? 1 : 0);
        double yaw = Math.toRadians(p.getYRot());
        double dx = -Math.sin(yaw) * fwd - Math.cos(yaw) * str, dz = Math.cos(yaw) * fwd - Math.sin(yaw) * str;
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return 0;
        Vec3 v = p.getDeltaMovement();
        double px = p.getX() + dx / len * 0.7 + v.x * 2, pz = p.getZ() + dz / len * 0.7 + v.z * 2;
        int by = Mth.floor(p.getY() + 0.01);
        NavWorld nav = new NavWorld(lv);
        int deepest = 0;
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                int cx = Mth.floor(px + 0.3 * sx), cz = Mth.floor(pz + 0.3 * sz);
                if (!nav.passable(cx, by, cz) || !nav.passable(cx, by + 1, cz)) continue;
                int fd = nav.fallDistance(cx, by, cz, 2);
                if (fd < 0) return -1;
                deepest = Math.max(deepest, fd);
            }
        }
        return deepest;
    }

    /**
     * Last line of defence against walking off a ledge by accident: when the next half block of movement would
     * put any corner of the player over a drop of two or more blocks, and the route is not meant to drop there,
     * crouch. Crouching cannot slip off an edge.
     */
    private void edgeGuard(LocalPlayer p, ClientLevel lv, Minecraft mc) {
        if (exec == null || exec.leaving || !p.onGround()) return;
        if (!(exec.forward || exec.left || exec.right || exec.back)) return;
        Options o = mc.options;
        double fwd = (exec.forward ? 1 : 0) - (exec.back ? 1 : 0), str = (exec.right ? 1 : 0) - (exec.left ? 1 : 0);
        double yaw = Math.toRadians(p.getYRot());
        double dx = -Math.sin(yaw) * fwd - Math.cos(yaw) * str, dz = Math.cos(yaw) * fwd - Math.sin(yaw) * str;
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return;
        Vec3 v = p.getDeltaMovement();
        double px = p.getX() + dx / len * 0.5 + v.x * 2, pz = p.getZ() + dz / len * 0.5 + v.z * 2;
        int by = Mth.floor(p.getY() + 0.01);
        NavWorld nav = new NavWorld(lv);
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                int cx = Mth.floor(px + 0.3 * sx), cz = Mth.floor(pz + 0.3 * sz);
                if (!nav.passable(cx, by, cz) || !nav.passable(cx, by + 1, cz)) continue;     // a wall, not a drop
                if (nav.fallDistance(cx, by, cz, 1) < 0) { setKey(o.keyShift, true); return; }
            }
        }
    }

    private void stopRoute(Minecraft mc) {
        Options o = mc.options;
        exec = null;
        releaseKey(o.keyUp); releaseKey(o.keyLeft); releaseKey(o.keyRight); releaseKey(o.keyDown);
        releaseKey(o.keySprint); releaseKey(o.keyJump); releaseKey(o.keyAttack); releaseKey(o.keyShift);
        navTriggerAt = -1;
    }

    /**
     * Walks back to the nearest announced chest that was seen but not opened (the route was busy, or it was
     * out of reach). Plans to a standing cell within arm's length of it. Gives up after a couple of tries.
     */
    private boolean startRecall(LocalPlayer p, ClientLevel lv, long now) {
        if (pendingChests.isEmpty()) return false;
        Vec3 pos = p.position();
        long bestKey = Long.MIN_VALUE;
        double best = Double.MAX_VALUE;
        for (java.util.Iterator<Map.Entry<Long, Long>> it = pendingChests.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Long, Long> e = it.next();
            BlockPos c = BlockPos.of(e.getKey());
            Long ex = excludedUntil.get(e.getKey());
            if (now - e.getValue() > PENDING_TTL_MS || !lv.getBlockState(c).is(Blocks.CHEST)) { it.remove(); continue; }
            if (ex != null && ex > now) continue;
            if (recallTries.getOrDefault(e.getKey(), 0) >= RECALL_MAX_TRIES) continue;
            double d = Vec3.atCenterOf(c).distanceTo(pos);
            if (d <= RECALL_RANGE && d < best) { best = d; bestKey = e.getKey(); }
        }
        if (bestKey == Long.MIN_VALUE) return false;
        recallCooldownUntil = now + 600;
        recallTries.merge(bestKey, 1, Integer::sum);

        BlockPos chest = BlockPos.of(bestKey);
        int sx = Mth.floor(p.getX()), sy = Mth.floor(p.getY() + 0.01), sz = Mth.floor(p.getZ());
        NavWorld nav = new NavWorld(lv);
        JumpProfile jp = JumpProfile.of(p);
        // candidate standing cells around the chest, nearest to us first (feet level with or below the chest)
        List<int[]> cand = new ArrayList<>();
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) for (int dy = -2; dy <= 0; dy++) {
            int x = chest.getX() + dx, y = chest.getY() + dy, z = chest.getZ() + dz;
            if (!nav.standable(x, y, z)) continue;
            Vec3 eye = new Vec3(x + 0.5, y + 1.62, z + 0.5);
            if (eye.distanceTo(Vec3.atCenterOf(chest)) > 3.6) continue;
            cand.add(new int[]{x, y, z});
        }
        cand.sort(java.util.Comparator.comparingDouble(c -> Math.abs(c[0] + 0.5 - p.getX()) + Math.abs(c[1] - p.getY()) * 2 + Math.abs(c[2] + 0.5 - p.getZ())));
        int minX = Math.min(sx, chest.getX()) - 8, maxX = Math.max(sx, chest.getX()) + 8;
        int minZ = Math.min(sz, chest.getZ()) - 8, maxZ = Math.max(sz, chest.getZ()) + 8;
        int minY = Math.min(sy, chest.getY()) - NAV_DEPTH, maxY = Math.max(sy, chest.getY()) + 3;
        AStar.Bounds bounds = (x, y, z) -> x >= minX && x <= maxX && z >= minZ && z <= maxZ && y >= minY && y <= maxY;
        for (int i = 0; i < Math.min(cand.size(), 6); i++) {
            int[] c = cand.get(i);
            AStar.Result res = AStar.find(nav, sx, sy, sz, c[0], c[2], c[1], jp, readToggle(w_jump, true), bounds, 4000);
            if (res != null && res.complete() && res.steps().size() >= 2) {
                exec = new PathExecutor(res.steps(), rnd, now);
                exec.laneYaw = laneYaw;
                recallTarget = bestKey;
                return true;
            }
        }
        pendingChests.remove(bestKey);       // no way there
        return false;
    }

    // ── Chests ────────────────────────────────────────────────────────────────

    /**
     * True when this chest first appeared close in time to a "You uncovered a treasure chest!" message,
     * i.e. it is one of the chests that message was about (not a leftover or someone else's).
     */
    private boolean isAnnounced(long firstSeenMs) {
        for (long a : announceTimes) {
            if (Math.abs(firstSeenMs - a) <= FRESH_MS) return true;
        }
        return false;
    }

    /** Announced chests within reach and line of sight that haven't just been clicked / looted. */
    private List<BlockPos> findChests(LocalPlayer p, ClientLevel lv, long now) {
        if (tickNo % 40 == 0) {
            excludedUntil.values().removeIf(until -> until < now);
            chestFirstSeen.values().removeIf(seen -> now - seen > 60_000);
            while (!announceTimes.isEmpty() && now - announceTimes.peekFirst() > 20_000) announceTimes.pollFirst();
        }

        Vec3 eye = p.getEyePosition();
        double reach = Math.min(p.blockInteractionRange() - 0.25, 4.6);
        int r = (int) Math.ceil(reach) + 2;
        BlockPos base = BlockPos.containing(eye);
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        List<BlockPos> out = new ArrayList<>(4);

        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    m.set(base.getX() + dx, base.getY() + dy, base.getZ() + dz);
                    if (!lv.getBlockState(m).is(Blocks.CHEST)) continue;
                    long key = m.asLong();
                    long firstSeen = chestFirstSeen.computeIfAbsent(key, k -> now);
                    if (!isAnnounced(firstSeen)) continue;      // not one the message was about
                    Long until = excludedUntil.get(key);
                    if (until != null && until > now) continue;
                    pendingChests.putIfAbsent(key, now);          // remember it even if it can't be opened yet
                    Vec3 center = Vec3.atCenterOf(m);
                    if (center.distanceTo(eye) > reach) continue;
                    BlockHitResult hit = lv.clip(new ClipContext(
                            eye, center, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
                    if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(m)) {
                        out.add(m.immutable());
                    }
                }
            }
        }
        return out;
    }

    /** Keeps the current target while it is still valid, otherwise picks the chest nearest to where the camera points. */
    private void pickTarget(LocalPlayer p, List<BlockPos> chests) {
        if (targetChest != null && chests.contains(targetChest)) return;
        targetChest = null;
        if (chests.isEmpty()) return;

        Vec3 eye = p.getEyePosition();
        double best = Double.MAX_VALUE;
        for (BlockPos c : chests) {
            Vec3 v = Vec3.atCenterOf(c);
            double dx = v.x - eye.x, dy = v.y - eye.y, dz = v.z - eye.z;
            double d = AimMath.poseDistance(p.getYRot(), p.getXRot(), AimMath.yawTo(dx, dz), AimMath.pitchTo(dx, dy, dz));
            if (d < best) { best = d; targetChest = c; }
        }
        aimPoint = null;
        // Aim somewhere on the chest, not always dead centre.
        aimOffset = new Vec3((rnd.nextDouble() - 0.5) * 0.30, (rnd.nextDouble() - 0.6) * 0.22, (rnd.nextDouble() - 0.5) * 0.30);
    }

    /** A point on the chest, near where a hand would aim, that a ray from the eye really hits (not a block in front of it). */
    private Vec3 chooseAim(LocalPlayer p, ClientLevel lv, BlockPos chest) {
        Vec3 eye = p.getEyePosition();
        Vec3 ctr = Vec3.atCenterOf(chest);
        for (int i = 0; i < 16; i++) {
            Vec3 t = i == 0 ? ctr.add(0, -0.05, 0).add(aimOffset)
                    : i == 1 ? ctr
                    : ctr.add((rnd.nextDouble() - 0.5) * 0.6, (rnd.nextDouble() - 0.5) * 0.55, (rnd.nextDouble() - 0.5) * 0.6);
            Vec3 end = eye.add(t.subtract(eye).normalize().scale(6.0));
            BlockHitResult h = lv.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
            if (h.getType() == HitResult.Type.BLOCK && h.getBlockPos().equals(chest)) return t;
        }
        return ctr;
    }

    /** True when the game's own crosshair is on one of the clickable chests. */
    private boolean crosshairOnChest(Minecraft mc, ClientLevel lv, List<BlockPos> chests) {
        if (chests.isEmpty()) return false;
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return false;
        BlockPos bp = hit.getBlockPos();
        return lv.getBlockState(bp).is(Blocks.CHEST) && chests.contains(bp);
    }

    // ── Game messages (called from AbsentClient) ──────────────────────────────

    public static void onGameMessage(Component message, boolean overlay) {
        Mining m = active;
        if (m == null || overlay || m.loot == null) return;
        m.handleMessage(message.getString());
    }

    private void handleMessage(String s) {
        long now = nowMs();
        if (s.contains("You uncovered a treasure chest")) {
            announceTimes.addLast(now);
            loot.onChestAnnounced(now);
        } else if (s.contains("CHEST LOCKPICKED")) {
            loot.onLockpicked(now);
            chestsLooted++;
            if (lastClickKey != Long.MIN_VALUE) {
                excludedUntil.put(lastClickKey, now + LOOTED_EXCLUDE_MS);
                pendingChests.remove(lastClickKey);
            }
        }
    }

    // ── Rotation ──────────────────────────────────────────────────────────────

    /**
     * Runs once per RENDERED frame (see {@code AbsentClient}). Moves the view a little toward the camera
     * filter's goal, in whole mouse counts, and updates the previous-rotation fields exactly as
     * {@code Entity#turn} does so the view follows at once. Doing this every frame instead of once per
     * tick is what makes the motion continuous.
     */
    public void frame() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        long nowN = System.nanoTime();
        if (p == null || paused || finished || mc.gui.screen() != null) { lastFrameNanos = 0; return; }
        if (lastFrameNanos == 0) { lastFrameNanos = nowN; return; }
        double dt = (nowN - lastFrameNanos) * 1e-9;
        lastFrameNanos = nowN;

        Options o = mc.options;
        double step = (readToggle(w_mouseStep, true) && !o.smoothCamera)
                ? AimMath.mouseStepDeg(o.sensitivity().get()) : 0.0;

        double curYaw = p.getYRot(), curPitch = p.getXRot();
        camera.frame(nowN * 1e-9, dt, curYaw, curPitch, step);

        float newPitch = (float) Humanizer.clamp(curPitch + camera.dPitch, -90.0, 90.0);
        float appliedPitch = newPitch - (float) curPitch;
        if (Math.abs(appliedPitch - camera.dPitch) > 1e-4) camera.clearPitchState();
        p.setYRot((float) (curYaw + camera.dYaw));
        p.setXRot(newPitch);
        p.yRotO += (float) camera.dYaw;
        p.xRotO = (float) Humanizer.clamp(p.xRotO + appliedPitch, -90.0, 90.0);
    }

    // ── Settings ──────────────────────────────────────────────────────────────

    private void bindWidgets() {
        w_stopHurt     = find(ToggleWidget.class,       "Stop When Hurt",        "General");
        w_stopStuck    = find(ToggleWidget.class,       "Stop When Stuck",       "General");
        w_stuckSec     = find(SliderWidget.class,       "Stuck Timeout (s)",     "General");
        w_maxYChange   = find(SliderWidget.class,       "Max Y Change (blocks)", "General");
        w_laneLength   = find(SliderWidget.class,       "Lane Length (blocks)",  "General");
        w_serpentine   = find(ToggleWidget.class,       "Serpentine Lanes",      "General");
        w_spacing      = find(SliderWidget.class,       "Lane Spacing (blocks)", "General");
        w_zoneSize     = find(SliderWidget.class,       "Zone Size (blocks)",    "General");
        w_wholeHollows = find(ToggleWidget.class,       "Whole Hollows",         "General");
        w_stepSide     = find(DropdownWidget.class,     "Step Side",             "General");
        w_snapCardinal = find(ToggleWidget.class,       "Snap To Cardinal",      "General");
        w_alertSound   = find(ToggleWidget.class,       "Alert Sound",           "General");
        w_avoid        = find(ToggleWidget.class,       "Avoid Hazards",         "General");
        w_clear        = find(ToggleWidget.class,       "Clear Obstacles",       "General");
        w_jump         = find(ToggleWidget.class,       "Jump Gaps",             "General");
        w_detour       = find(SliderWidget.class,       "Max Detour (blocks)",   "General");
        w_method       = find(DropdownWidget.class,     "Method",                "Tuning");
        w_reaction     = find(DoubleSliderWidget.class, "Chest Reaction (ms)",   "Tuning");
        w_clickDelay   = find(DoubleSliderWidget.class, "First Click Delay (ms)", "Tuning");
        w_mouseStep    = find(ToggleWidget.class,       "Mouse Step Rotation",   "Tuning");
    }

    /** Pushes the current slider values into the models (so tuning works while running). */
    private void applySettings() {
        boolean forward = w_method == null || !"Strafe".equals(w_method.getCurrent());
        laneKeeper.setPrior(forward ? 0.0 : STRAFE_VIEW_PRIOR);
        if (sweep == null) sweepParams.forward = forward;      // the method is fixed once the macro is running
        // Everything about the sweep comes from the method: Forward and Strafe each have their own measured shape.
        if (sweepParams.forward) {
            sweepParams.yawAmpDeg    = FWD_YAW;
            sweepParams.pitchAmpDeg  = FWD_PITCH;
            sweepParams.periodSec    = FWD_PERIOD_MS / 1000.0;
            sweepParams.pitchLeadDeg = FWD_LEAD;
            sweepParams.strafe       = false;
        } else {
            sweepParams.yawAmpDeg    = STR_YAW;
            sweepParams.pitchAmpDeg  = STR_PITCH;
            sweepParams.periodSec    = STR_PERIOD_MS / 1000.0;
            sweepParams.pitchLeadDeg = STR_LEAD;
            sweepParams.strafe       = true;
        }
        if (w_reaction != null) {
            lootCfg.reactP10 = w_reaction.getMinValue();
            lootCfg.reactP90 = Math.max(w_reaction.getMaxValue(), w_reaction.getMinValue() + 1);
            // The recorded reaction is skewed (median close to the fast end), so keep the median low in the range.
            lootCfg.reactMedian = lootCfg.reactP10 + 0.15 * (lootCfg.reactP90 - lootCfg.reactP10);
        }
        if (w_clickDelay != null) {
            lootCfg.clickP10 = w_clickDelay.getMinValue();
            lootCfg.clickP90 = Math.max(w_clickDelay.getMaxValue(), w_clickDelay.getMinValue() + 1);
        }
    }

    @SuppressWarnings("unchecked")
    private <T extends Widget> T find(Class<T> type, String widgetName, String sub) {
        for (Widget w : WidgetManager.WIDGETS) {
            if (w.getClass() == type && w.getName().equals(widgetName) && sub.equals(w.getSubCategory())) {
                return (T) w;
            }
        }
        return null;
    }

    private static boolean readToggle(ToggleWidget w, boolean fallback) { return w != null ? w.isEnabled() : fallback; }
    private static double  readSlider(SliderWidget w, double fallback)  { return w != null ? w.getValue() : fallback; }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private void setKey(KeyMapping key, boolean down) {
        if (down) holdKey(key); else releaseKey(key);
    }

    private long nowMs() { return (System.nanoTime() - t0Nanos) / 1_000_000L; }

    private static void say(String text, ChatFormatting colour) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendSystemMessage(Component.literal("[Absent] " + text).withStyle(colour));
        }
    }

    private static String formatDuration(long ms) {
        long s = ms / 1000;
        return String.format("%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    }

    // ── HUD accessors ─────────────────────────────────────────────────────────

    /** Running time excluding paused periods. */
    public long getElapsedMs() {
        long end = paused ? pausedAtNanos : System.nanoTime();
        return Math.max(0, (end - t0Nanos - pausedTotalNanos) / 1_000_000L);
    }

    public int getChestsLooted() { return chestsLooted; }

    public double getChestsPerHour() {
        long ms = getElapsedMs();
        return ms < 15_000 ? 0 : chestsLooted * 3_600_000.0 / ms;
    }

    public String getPhaseLabel() {
        if (paused || screenHold) return "Paused";
        if (loot != null && loot.looting()) return "Looting";
        if (exec != null) return "Detour";
        return clearBlock != null ? "Clearing" : "Digging";
    }
}