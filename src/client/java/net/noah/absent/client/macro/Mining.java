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

    /** Camera chases the chest this fraction of the remaining angle per tick (~160 ms to settle). */
    private static final double AIM_ALPHA = 0.55;
    /** Camera eases back onto the sweep after looting / at start. */
    private static final double RETURN_ALPHA = 0.5;
    private static final double START_ALPHA = 0.35;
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
    private static final double LOOT_WOBBLE = 0.12;

    private static final long CLICK_RETRY_MS = 900;
    private static final long LOOTED_EXCLUDE_MS = 5000;

    /** A chest counts as "announced" if it first appeared within this long of a chest message (either side). */
    private static final long FRESH_MS = 1500;

    // Measured sweep shapes (see SweepModel).
    private static final double FWD_YAW = 22.0, FWD_PITCH = 12.0, FWD_PERIOD_MS = 550.0, FWD_LEAD = 79.0;
    private static final double STR_YAW = 24.8, STR_PITCH = 13.0, STR_PERIOD_MS = 866.0, STR_LEAD = 76.0;

    // ── Settings (looked up on start) ─────────────────────────────────────────

    private ToggleWidget       w_stopHurt, w_stopStuck, w_snapCardinal, w_alertSound, w_mouseStep;
    private SliderWidget       w_stuckSec, w_maxYChange, w_laneLength;
    private SliderWidget       w_sweepYaw, w_sweepPitch, w_sweepPeriod, w_pitchCenter;
    private DoubleSliderWidget w_reaction, w_clickDelay;
    private DropdownWidget     w_method;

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
    private final LaneKeeper laneKeeper = new LaneKeeper();
    private double pitchDrift;

    private long t0Nanos;
    private long tickNo;
    private long pausedAtNanos;
    private long pausedTotalNanos;

    private int smoothTicks;
    private double smoothAlpha = START_ALPHA;

    /** Per-frame camera follower; the tick sets its target, {@link #frame()} moves the view. */
    private final CameraFilter camera = new CameraFilter();
    private long lastFrameNanos;

    // chest handling
    private BlockPos targetChest;
    private Vec3 aimOffset;          // set whenever a target is chosen
    private final Map<Long, Long> excludedUntil = new HashMap<>();
    /** When each chest block was first noticed (ms on the macro clock). */
    private final Map<Long, Long> chestFirstSeen = new HashMap<>();
    /** Recent "You uncovered a treasure chest!" times (ms on the macro clock). */
    private final ArrayDeque<Long> announceTimes = new ArrayDeque<>();
    private long lastClickKey = Long.MIN_VALUE;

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
        laneKeeper.reset();
        pitchDrift = 0;

        sweep = null;                      // lets applySettings() re-read the Method dropdown for this run
        applySettings();
        sweep = new SweepModel(sweepParams, rnd);
        loot = new LootSequencer(lootCfg, rnd);

        targetChest = null;
        excludedUntil.clear();
        chestFirstSeen.clear();
        announceTimes.clear();
        lastClickKey = Long.MIN_VALUE;
        posHistory.clear();
        chestsLooted = 0;

        t0Nanos = System.nanoTime();
        pausedTotalNanos = 0;
        tickNo = 0;
        smoothTicks = 10;
        smoothAlpha = START_ALPHA;
        camera.reset();
        lastFrameNanos = 0;

        say("Started (" + (sweepParams.forward ? "Forward" : "Strafe") + " method). Lane heading "
                + String.format("%.0f", AimMath.wrap(laneYaw)) + " deg.", ChatFormatting.GREEN);
    }

    @Override
    public void stop() {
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
        posHistory.clear();
        announceTimes.clear();
        chestFirstSeen.clear();
        smoothTicks = 8;
        smoothAlpha = START_ALPHA;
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
        // Lane: where the invisible line is relative to us decides the view's centre heading and nudges A/D taps.
        double steer = steerLane(p);
        sweep.setStrafeBias(laneKeeper.strafeBias());
        sweep.step(TICK_SEC);

        double yawC   = laneYaw + steer;
        double pitchC = Humanizer.clamp(readSlider(w_pitchCenter, -3.0) + pitchDrift, -40, 25);
        // The camera runs a little behind its goal (see SWEEP_LEAD_SEC), so aim at where the sweep will be, and
        // boost it slightly to cancel the spring's amplitude loss so the on-screen swing equals the setting.
        double comp = ampCompensation(sweep.periodSec());
        double sweepYaw   = yawC + comp * sweep.yawOffsetAhead(SWEEP_LEAD_SEC);
        double sweepPitch = pitchC + comp * sweep.pitchOffsetAhead(SWEEP_LEAD_SEC);

        // ── Chests ───────────────────────────────────────────────────────────
        List<BlockPos> chests = findChests(p, lv, now);
        pickTarget(p, chests);
        boolean onChest = crosshairOnChest(mc, lv, chests);
        loot.update(now, chests.size(), onChest);

        if (loot.clickedNow() && targetChest != null) {
            lastClickKey = targetChest.asLong();
            excludedUntil.put(lastClickKey, now + CLICK_RETRY_MS);
            targetChest = null;      // choose the next chest afresh
        }

        // ── Camera ───────────────────────────────────────────────────────────
        double desYaw = sweepYaw, desPitch = sweepPitch, tau = SWEEP_TAU;
        if (loot.looting() && targetChest != null) {
            Vec3 eye = p.getEyePosition();
            Vec3 aim = Vec3.atCenterOf(targetChest).add(0, -0.05, 0).add(aimOffset);
            double dx = aim.x - eye.x, dy = aim.y - eye.y, dz = aim.z - eye.z;
            // Hold the aim steady while the click is going out: the key press set now is processed by the
            // game next tick, and it must still find the crosshair on the chest.
            double wobble = loot.wantUse() ? 0.0 : LOOT_WOBBLE;
            desYaw   = AimMath.yawTo(dx, dz)        + wobble * sweep.yawOffset();
            desPitch = AimMath.pitchTo(dx, dy, dz)  + wobble * sweep.pitchOffset();
            tau = alphaToTau(AIM_ALPHA * (0.9 + 0.2 * rnd.nextDouble()));
            smoothTicks = 6;
            smoothAlpha = RETURN_ALPHA;
        } else if (smoothTicks > 0) {
            tau = alphaToTau(smoothAlpha);
            smoothTicks--;
        }
        camera.setTarget(desYaw, desPitch, tau, System.nanoTime() * 1e-9, p.getYRot(), p.getXRot());

        // ── Keys ─────────────────────────────────────────────────────────────
        // Movement keys keep following the sweep while looting, exactly as in the recording
        // (only attack is released); the camera aim is what changes.
        Options o = mc.options;
        holdKey(o.keyShift);                                   // sneak the whole time
        setKey(o.keyUp,    sweep.keyW());
        setKey(o.keyLeft,  sweep.keyA());
        setKey(o.keyRight, sweep.keyD());
        setKey(o.keyAttack, loot.wantAttack());
        setKey(o.keyUse,    loot.wantUse());
    }

    /** Gain the camera spring loses at the sweep frequency, as a boost factor (about 1.1 at 0.55 s). */
    private static double ampCompensation(double periodSec) {
        double wt = 2.0 * Math.PI / Math.max(0.2, periodSec) * SWEEP_TAU;
        return 1.0 + wt * wt;
    }

    // ── Failsafes ─────────────────────────────────────────────────────────────

    /** @return false if the macro was stopped. */
    private boolean checkFailsafes(LocalPlayer p, long now) {
        if (readToggle(w_stopHurt, true) && p.hurtTime > 0) {
            fail("You took damage.");
            return false;
        }
        double maxY = readSlider(w_maxYChange, 4);
        if (maxY > 0 && Math.abs(p.getY() - startY) > maxY) {
            fail("Your Y level changed by more than " + (int) maxY + " blocks.");
            return false;
        }
        double laneLen = readSlider(w_laneLength, 0);
        if (laneLen > 0) {
            double[] fwd = AimMath.laneForward(laneYaw);
            double along = (p.getX() - startX) * fwd[0] + (p.getZ() - startZ) * fwd[1];
            if (along >= laneLen) {
                finish("Lane complete (" + (int) laneLen + " blocks).");
                return false;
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
    private double steerLane(LocalPlayer p) {
        double[] right = AimMath.laneRight(laneYaw);
        double cross = (p.getX() - startX) * right[0] + (p.getZ() - startZ) * right[1];   // + = right of the lane
        pitchDrift = Humanizer.ouStep(rnd, pitchDrift, 0, 0.005, 2.0);
        return laneKeeper.step(cross, rnd);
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
        int r = (int) Math.ceil(reach) + 1;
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
        // Aim somewhere on the chest, not always dead centre.
        aimOffset = new Vec3((rnd.nextDouble() - 0.5) * 0.30, (rnd.nextDouble() - 0.6) * 0.22, (rnd.nextDouble() - 0.5) * 0.30);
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
            if (lastClickKey != Long.MIN_VALUE) excludedUntil.put(lastClickKey, now + LOOTED_EXCLUDE_MS);
        }
    }

    // ── Rotation ──────────────────────────────────────────────────────────────

    /** The old "fraction of the remaining angle per tick" settings expressed as a spring time constant. */
    private static double alphaToTau(double alpha) {
        double a = Humanizer.clamp(alpha, 0.01, 0.99);
        return -CameraFilter.TICK_SEC / Math.log(1.0 - a);
    }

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
        w_snapCardinal = find(ToggleWidget.class,       "Snap To Cardinal",      "General");
        w_alertSound   = find(ToggleWidget.class,       "Alert Sound",           "General");
        w_method       = find(DropdownWidget.class,     "Method",                "Tuning");
        w_sweepYaw     = find(SliderWidget.class,       "Sweep Yaw (deg)",       "Tuning");
        w_sweepPitch   = find(SliderWidget.class,       "Sweep Pitch (deg)",     "Tuning");
        w_sweepPeriod  = find(SliderWidget.class,       "Sweep Period (ms)",     "Tuning");
        w_pitchCenter  = find(SliderWidget.class,       "Pitch Center (deg)",    "Tuning");
        w_reaction     = find(DoubleSliderWidget.class, "Chest Reaction (ms)",   "Tuning");
        w_clickDelay   = find(DoubleSliderWidget.class, "First Click Delay (ms)", "Tuning");
        w_mouseStep    = find(ToggleWidget.class,       "Mouse Step Rotation",   "Tuning");
    }

    /** Pushes the current slider values into the models (so tuning works while running). */
    private void applySettings() {
        // The sliders are expressed in the Forward method's units. The Strafe method uses its own measured
        // shape, scaled by how far each slider is from the Forward default.
        boolean forward = w_method == null || !"Strafe".equals(w_method.getCurrent());
        double yawS    = readSlider(w_sweepYaw,    FWD_YAW);
        double pitchS  = readSlider(w_sweepPitch,  FWD_PITCH);
        double periodS = readSlider(w_sweepPeriod, FWD_PERIOD_MS);
        if (sweep == null) sweepParams.forward = forward;      // the method is fixed once the macro is running
        if (sweepParams.forward) {
            sweepParams.yawAmpDeg    = yawS;
            sweepParams.pitchAmpDeg  = pitchS;
            sweepParams.periodSec    = periodS / 1000.0;
            sweepParams.pitchLeadDeg = FWD_LEAD;
        } else {
            sweepParams.yawAmpDeg    = STR_YAW * yawS / FWD_YAW;
            sweepParams.pitchAmpDeg  = STR_PITCH * pitchS / FWD_PITCH;
            sweepParams.periodSec    = STR_PERIOD_MS * periodS / FWD_PERIOD_MS / 1000.0;
            sweepParams.pitchLeadDeg = STR_LEAD;
        }
        if (w_reaction != null) {
            lootCfg.reactP10 = w_reaction.getMinValue();
            lootCfg.reactP90 = Math.max(w_reaction.getMaxValue(), w_reaction.getMinValue() + 1);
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
        return loot != null && loot.looting() ? "Looting" : "Digging";
    }
}