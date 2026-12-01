package net.noah.absent.client.macro;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.noah.absent.client.gui.AbsentScreen;
import net.noah.absent.client.gui.widget.*;
import net.noah.absent.client.render.WaypointRenderer;

import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Farming macro — follows a route the player built by hand.
 *
 * The route (see {@link Route}) is an ordered list of waypoints.  Each waypoint
 * carries the inputs to hold from that waypoint until the next one is reached.
 *
 *   Warping : Start → waypoints… → End, then "/warp garden" and repeat.
 *   Looping : Start → waypoints… → back to Start, forever (no End).
 *
 * Yaw, pitch, speed and the farm's name are all player-defined (Setup tab).
 *
 * Reaction time
 * -------------
 * The "Reaction Time (ms)" setting is the ONLY delay in the macro.  It models a
 * human noticing they have reached the end of a lane: when a waypoint is reached
 * the current inputs KEEP being held for a random reaction time, and only when it
 * runs out do the inputs swap to the next leg.  Nothing is ever released at a
 * waypoint, so the player never stands still.  The same reaction time is used as
 * the pause after a warp.
 *
 * Start sequence
 * --------------
 * Warp first.  Then, if Automatic Mousemat is on and the player's yaw/pitch are
 * not already correct, run the mousemat sequence.  Then farm.
 *
 * Waypoint markers
 * ----------------
 * Start → green ("start"), middle waypoints → white ("wp_N"),
 * End → red ("end", warping only), Pause → yellow ("pause").
 */
public class Farming implements Macro {

    // ── State ─────────────────────────────────────────────────────────────────

    private final Minecraft mc  = Minecraft.getInstance();
    private final Random    rng = new Random();

    /** Which crop this instance is farming (e.g. "Wheat", "Potato"). */
    private String cropName;

    /** Whether tick() should be a no-op. */
    private boolean paused = false;

    /** True once start() validated the route; stop() only warps home if so. */
    private boolean started = false;

    /** Ticks remaining in a key-released pause (the wait after a warp / mousemat step). */
    private int delayTicksRemaining = 0;

    /** Start path: the post-warp wait is over → run the mousemat sequence next (if rotation is off). */
    private boolean pendingMousemat = false;

    // ── Waypoint-arrival reaction ─────────────────────────────────────────────
    //
    // When a waypoint is reached we do NOT stop.  We keep holding the current leg's
    // inputs for the reaction time, then swap to the next leg (or warp, at the End).

    /** True while the player is "reacting" to having reached a waypoint. */
    private boolean arrivalPending = false;
    /** Ticks of reaction time left before the inputs swap. */
    private int     arrivalTicks   = 0;
    /** Path index of the waypoint that was just reached. */
    private int     arrivedIndex   = 0;
    /** The reached waypoint was the End of a warping route. */
    private boolean arrivedIsEnd   = false;

    /** Index (into the current path) of the waypoint the player most recently left / is leaving. */
    private int fromIndex = 0;

    /** True when the player's position should be re-sampled as the start of the current leg. */
    private boolean originPending = true;

    /** Where the player was when the current leg began — used to detect passing a waypoint. */
    private Vec3 segmentOrigin = Vec3.ZERO;

    // ── Stats (read by AbsentHUD) ─────────────────────────────────────────────

    /** System.currentTimeMillis() when start() was called. */
    private long startTimeMs = 0;
    /** Total milliseconds spent paused, subtracted from elapsed time. */
    private long pausedMs     = 0;
    /** System.currentTimeMillis() when the current pause began. -1 if not paused. */
    private long pauseStartMs = -1;

    // ── Mousemat sequence state ───────────────────────────────────────────────

    /**
     * Phases of the Automatic Mousemat sequence.
     * IDLE        — sequence not active.
     * WAIT_TO_USE — delay before right-clicking the mousemat.
     * WAIT_FOR_SIGN — waiting for the sign GUI to open so we can write yaw/pitch.
     * WAIT_TO_ATTACK — delay before left-clicking to confirm.
     * DONE        — cleanup and hand off to normal macro loop.
     */
    private enum MousematPhase { IDLE, WAIT_TO_USE, WAIT_FOR_SIGN, WRITE_SIGN, WAIT_TO_ATTACK, FINISH_ATTACK, SWITCH_TO_TOOL, DONE }

    private MousematPhase mousematPhase           = MousematPhase.IDLE;
    /** Hotbar slot (0–8) of the Squeaky Mousemat; -1 when not in sequence. */
    private int           mousematSlot            = -1;
    /** Hotbar slot of the farming tool to switch back to after the sequence. */
    private int           mousematFarmingToolSlot = -1;

    /** True when the player is already in place (warped / unpaused), so DONE must not warp again. */
    private boolean       mousematSkipWarp        = false;

    /** True when the sequence was triggered by "Set Garden Spawn" — sends /setspawn instead of warping. */
    private boolean       mousematSetSpawnMode    = false;

    // ── Cached widget references (populated in start()) ───────────────────────

    private TextFieldWidget     w_yaw;
    private TextFieldWidget     w_pitch;
    private TextFieldWidget     w_speed;
    private DropdownWidget      w_farmType;
    private RouteWidget         w_route;
    private DoubleSliderWidget  w_reactionTime;
    private ToggleWidget        w_automaticMousemat;

    /** The currently selected / running Farming instance. */
    private static Farming activeInstance = null;

    // ── Macro lifecycle ───────────────────────────────────────────────────────

    public void onSelected(String name) {
        this.cropName  = name;
        activeInstance = this;
        cacheWidgets();
        refreshWaypoints(cropName);
    }

    /** Resolves and caches all widget references for this crop. Safe to call multiple times. */
    private void cacheWidgets() {
        w_yaw               = WidgetManager.CROP_YAW.get(cropName);
        w_pitch             = WidgetManager.CROP_PITCH.get(cropName);
        w_speed             = WidgetManager.CROP_SPEED.get(cropName);
        w_farmType          = WidgetManager.CROP_FARM_TYPE.get(cropName);
        w_route             = WidgetManager.CROP_ROUTE.get(cropName);
        w_reactionTime      = findWidget(DoubleSliderWidget.class, "Reaction Time (ms)",  "General");
        w_automaticMousemat = findWidget(ToggleWidget.class,       "Automatic Mousemat",  "General");
    }

    @Override
    public void start(String name) {
        this.cropName      = name;
        this.paused        = false;
        this.started       = false;
        this.pendingMousemat = false;
        this.arrivalPending  = false;
        this.fromIndex     = 0;
        this.originPending = true;
        activeInstance     = this;
        this.startTimeMs   = System.currentTimeMillis();
        this.pausedMs      = 0;
        this.pauseStartMs  = -1;

        cacheWidgets();
        refreshWaypoints(cropName);

        String problem = routeProblem();
        if (problem != null) {
            abortMacro("§cCan't start: " + problem);
            return;
        }
        started = true;

        // Warp first. Once the reaction time has passed, tick() checks yaw/pitch and
        // only runs the mousemat sequence if they are not already correct.
        releaseAllKeys();
        if (mc.player != null)
            mc.player.connection.sendCommand("warp garden");
        delayTicksRemaining = reactionDelayTicks();
        pendingMousemat     = isAutomaticMousematEnabled();
    }

    @Override
    public void stop() {
        releaseAllKeys();
        WaypointRenderer.clear("pause");

        boolean warpHome = started;

        paused              = false;
        started             = false;
        pendingMousemat     = false;
        arrivalPending      = false;
        delayTicksRemaining = 0;
        fromIndex           = 0;
        originPending       = true;
        startTimeMs         = 0;
        pausedMs            = 0;
        pauseStartMs        = -1;

        // Mousemat sequence reset
        mousematPhase           = MousematPhase.IDLE;
        mousematSlot            = -1;
        mousematFarmingToolSlot = -1;
        mousematSkipWarp        = false;
        mousematSetSpawnMode    = false;

        if (warpHome && mc.player != null)
            mc.player.connection.sendCommand("warp garden");
    }

    @Override
    public void pause() {
        paused = true;
        pauseStartMs = System.currentTimeMillis();
        releaseAllKeys();
        if (mc.player != null) {
            BlockPos pos = new BlockPos(
                    mc.player.blockPosition().getX(),
                    Mth.ceil(mc.player.getY()),
                    mc.player.blockPosition().getZ()
            );
            WaypointRenderer.set("pause", pos,
                    WaypointRenderer.R_YELLOW, WaypointRenderer.G_YELLOW, WaypointRenderer.B_YELLOW);
        }
    }

    @Override
    public void unpause() {
        paused = false;
        if (pauseStartMs != -1) {
            pausedMs += System.currentTimeMillis() - pauseStartMs;
            pauseStartMs = -1;
        }
        WaypointRenderer.clear("pause");
        originPending  = true;   // player may have moved while paused
        arrivalPending = false;  // any in-flight reaction is void
        if (isAutomaticMousematEnabled()) {
            mousematSkipWarp = true;   // already in place — don't warp
            beginMousematSequence();
        }
    }

    @Override
    public void tick() {
        if (paused || cropName == null) return;

        // The mousemat sequence is driven by AbsentClient via tickMousematIfActive()
        // so it also runs when the macro is STOPPED ("Set Garden Spawn").  Skip it
        // here to avoid double-ticking.
        if (mousematPhase != MousematPhase.IDLE) return;

        // Wait after a warp (keys are already released).
        if (delayTicksRemaining > 0) {
            delayTicksRemaining--;
            return;
        }

        // Warp has landed — fix yaw/pitch with the mousemat if they are off.
        if (pendingMousemat) {
            pendingMousemat  = false;
            mousematSkipWarp = true;    // we already warped
            beginMousematSequence();
            return;
        }

        boolean looping = isLooping();
        List<Route.Waypoint> path = currentPath(looping);
        if (path.size() < 2) {
            abortMacro("§cRoute changed — not enough waypoints to continue.");
            return;
        }

        // Route was edited while paused and the index no longer fits — restart from Start.
        int lastFrom = looping ? path.size() - 1 : path.size() - 2;
        if (fromIndex > lastFrom || (arrivalPending && arrivedIndex >= path.size())) {
            fromIndex      = 0;
            originPending  = true;
            arrivalPending = false;
        }

        // ── Reacting to a reached waypoint: keep doing what we were doing. ────
        if (arrivalPending) {
            if (arrivalTicks > 0) {
                arrivalTicks--;
                applyInputs(path.get(fromIndex).inputs);
                return;
            }
            arrivalPending = false;
            if (arrivedIsEnd) {
                executeWarp();
                return;
            }
            // Reaction time is up: swap to the next leg's inputs.
            fromIndex     = arrivedIndex;
            originPending = true;
            applyInputs(path.get(fromIndex).inputs);
            return;
        }

        if (originPending) {
            if (mc.player != null) segmentOrigin = mc.player.position();
            originPending = false;
        }

        int nextIndex = (fromIndex + 1) % path.size();
        Route.Waypoint from = path.get(fromIndex);
        Route.Waypoint to   = path.get(nextIndex);

        if (hasReached(to.pos)) {
            // Don't stop: keep the current inputs for the reaction time, then swap.
            arrivalPending = true;
            arrivalTicks   = reactionDelayTicks();
            arrivedIndex   = nextIndex;
            arrivedIsEnd   = !looping && nextIndex == path.size() - 1;
            applyInputs(from.inputs);
            return;
        }

        applyInputs(from.inputs);
    }

    // ── Route following ───────────────────────────────────────────────────────

    private boolean isLooping() {
        return w_farmType != null && "Looping".equals(w_farmType.getCurrent());
    }

    private List<Route.Waypoint> currentPath(boolean looping) {
        if (w_route == null) return List.of();
        return w_route.route().path(looping);
    }

    private String routeProblem() {
        if (w_route == null) return "no route found for " + cropName + ".";
        return w_route.route().validate(isLooping());
    }

    /** Warping farm: warp home and start the route over, after a reaction-time wait. */
    private void executeWarp() {
        releaseAllKeys();
        if (mc.player != null)
            mc.player.connection.sendCommand("warp garden");
        delayTicksRemaining = reactionDelayTicks();
        fromIndex     = 0;
        originPending = true;
    }

    /**
     * True when the player is within 0.5 blocks of the waypoint (horizontally) or
     * has travelled past it along the current leg — fast movement can skip the
     * 0.5 radius entirely, so passing it counts too.
     */
    private boolean hasReached(BlockPos target) {
        if (mc.player == null) return false;
        Vec3 p = mc.player.position();
        double tx = target.getX() + 0.5, tz = target.getZ() + 0.5;

        double dx = tx - p.x, dz = tz - p.z;
        if (dx * dx + dz * dz <= 0.25) return true;

        double sx = tx - segmentOrigin.x, sz = tz - segmentOrigin.z;
        double len2 = sx * sx + sz * sz;
        if (len2 < 0.25) return true; // leg shorter than half a block — already there

        double px = p.x - segmentOrigin.x, pz = p.z - segmentOrigin.z;
        double t = (px * sx + pz * sz) / len2;
        if (t < 1.0) return false;

        double lateral = Math.abs(px * sz - pz * sx) / Math.sqrt(len2);
        return lateral <= 1.5;
    }

    /** Holds exactly the keys in {@code inputs} and releases every other route key. */
    private void applyInputs(Set<Route.Input> inputs) {
        setKey(mc.options.keyUp,     inputs.contains(Route.Input.FORWARD));
        setKey(mc.options.keyDown,   inputs.contains(Route.Input.BACKWARD));
        setKey(mc.options.keyLeft,   inputs.contains(Route.Input.LEFT));
        setKey(mc.options.keyRight,  inputs.contains(Route.Input.RIGHT));
        setKey(mc.options.keyAttack, inputs.contains(Route.Input.ATTACK));
        setKey(mc.options.keySprint, inputs.contains(Route.Input.SPRINT));
        setKey(mc.options.keyJump,   inputs.contains(Route.Input.JUMP));
    }

    private void setKey(net.minecraft.client.KeyMapping key, boolean down) {
        if (down) holdKey(key); else releaseKey(key);
    }

    /** Sends a client-side chat message and stops the macro. */
    private void abortMacro(String message) {
        if (mc.player != null)
            mc.player.sendSystemMessage(net.minecraft.network.chat.Component.literal(message));
        MacroManager.stop();
    }

    // ── Automatic Mousemat sequence ───────────────────────────────────────────

    private boolean isAutomaticMousematEnabled() {
        return w_automaticMousemat != null && w_automaticMousemat.isEnabled();
    }

    /**
     * Locates the Squeaky Mousemat in the player's hotbar (slots 0–8).
     * Returns the slot index, or -1 if not found.
     */
    private int findMousematSlot() {
        if (mc.player == null) return -1;
        var inv = mc.player.getInventory();
        for (int i = 0; i < 9; i++) {
            var stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.getHoverName().getString().contains("Squeaky Mousemat"))
                return i;
        }
        return -1;
    }

    /**
     * Finds the first hotbar slot whose item lore contains "farming tool"
     * (case-insensitive). Returns -1 if none found.
     */
    private int findFarmingToolSlot() {
        if (mc.player == null) return -1;
        var inv = mc.player.getInventory();
        for (int i = 0; i < 9; i++) {
            var stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            if (getItemLore(stack).stream()
                    .anyMatch(line -> line.toLowerCase().contains("farming tool")))
                return i;
        }
        return -1;
    }

    /**
     * Returns all lore lines of {@code stack} as plain strings, or an empty list
     * if the item has no lore.
     */
    private java.util.List<String> getItemLore(net.minecraft.world.item.ItemStack stack) {
        var lore = stack.get(net.minecraft.core.component.DataComponents.LORE);
        if (lore == null) return java.util.Collections.emptyList();
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (var comp : lore.lines())
            lines.add(comp.getString());
        return lines;
    }

    /**
     * Reads the mousemat item's lore to find "Selected Pitch: X" and
     * "Selected Yaw: X" values. Returns a float[2] = {yaw, pitch} if both are
     * found, or null if either is missing or unparseable.
     * The search is case-insensitive.
     */
    private float[] readMousematSettings(net.minecraft.world.item.ItemStack stack) {
        Float yaw = null, pitch = null;
        for (String line : getItemLore(stack)) {
            String lower = line.toLowerCase();
            try {
                if (lower.contains("selected yaw:")) {
                    yaw = Float.parseFloat(line.substring(lower.indexOf("selected yaw:") + 13).trim());
                } else if (lower.contains("selected pitch:")) {
                    pitch = Float.parseFloat(line.substring(lower.indexOf("selected pitch:") + 15).trim());
                }
            } catch (NumberFormatException ignored) {}
        }
        return (yaw != null && pitch != null) ? new float[]{ yaw, pitch } : null;
    }

    /** True when the player's current yaw/pitch already match the farm's (within a hair). */
    private boolean rotationCorrect(float targetYaw, float targetPitch) {
        if (mc.player == null) return false;
        return Math.abs(Mth.wrapDegrees(mc.player.getYRot() - targetYaw)) < 0.05f
                && Math.abs(mc.player.getXRot() - targetPitch) < 0.05f;
    }

    /**
     * Entry point for the mousemat sequence, called after the start warp and from unpause().
     *
     * Decision tree:
     *  1. Yaw/pitch already correct → skip the mousemat entirely, just equip the farming tool.
     *  2. Mousemat lore already has the right yaw/pitch → skip use+sign, go straight to attack.
     *  3. Otherwise → full sequence: use → sign → attack.
     */
    private void beginMousematSequence() {
        if (mc.player == null) {
            abortMousemat("§cAutomatic Mousemat: player is null.");
            return;
        }
        int farmingToolSlot = findFarmingToolSlot();
        if (farmingToolSlot == -1) {
            abortMousemat("§cAutomatic Mousemat: no item with \"Farming Tool\" lore found in hotbar.");
            return;
        }
        mousematFarmingToolSlot = farmingToolSlot;

        float targetYaw   = getBaseYaw();
        float targetPitch = getBasePitch();

        // ── Check 1: are pitch and yaw already correct? Then the mousemat isn't needed. ──
        if (rotationCorrect(targetYaw, targetPitch)) {
            mousematPhase       = MousematPhase.SWITCH_TO_TOOL;
            delayTicksRemaining = 5;
            return;
        }

        int slot = findMousematSlot();
        if (slot == -1) {
            abortMousemat("§cAutomatic Mousemat: Squeaky Mousemat not found in hotbar.");
            return;
        }
        mousematSlot = slot;

        // ── Check 2: does the mousemat lore already match? ────────────────────
        var stack    = mc.player.getInventory().getItem(slot);
        float[] saved = readMousematSettings(stack);
        if (saved != null && saved[0] == targetYaw && saved[1] == targetPitch) {
            mc.player.getInventory().setSelectedSlot(slot);
            mousematPhase       = MousematPhase.WAIT_TO_ATTACK;
            delayTicksRemaining = 5;
            return;
        }

        // ── Full sequence: use mousemat to open sign, write values, attack ────
        mc.player.getInventory().setSelectedSlot(slot);
        mousematPhase       = MousematPhase.WAIT_TO_USE;
        delayTicksRemaining = 5;
    }

    /**
     * Triggers the mousemat sequence on the active instance, but instead of
     * warping at the end, sends "/setspawn" to lock in the garden spawn point.
     * Safe to call from the GUI button — no-ops if no instance is active.
     */
    public static void beginSetSpawnSequence() {
        if (activeInstance == null) return;
        Minecraft.getInstance().gui.setScreen(null);
        activeInstance.mousematSetSpawnMode = true;
        activeInstance.beginMousematSequence();
    }

    /** Returns true when a mousemat sequence is active (any phase other than IDLE). */
    public boolean isMousematSequenceActive() {
        return mousematPhase != MousematPhase.IDLE;
    }

    /**
     * Public entry point so {@code AbsentClient} can drive the sequence
     * even when the macro is not in the RUNNING state (e.g. "Set Garden Spawn").
     */
    public void tickMousematIfActive() {
        if (mousematPhase != MousematPhase.IDLE) tickMousematSequence();
    }

    /**
     * Per-tick driver for the mousemat sequence.
     * Gates on {@link #delayTicksRemaining}; each phase acts once that drains.
     */
    private void tickMousematSequence() {
        if (delayTicksRemaining > 0) {
            delayTicksRemaining--;
            return;
        }

        switch (mousematPhase) {

            case WAIT_TO_USE -> {
                // Hold right-click for ~100ms (2 ticks) so the server registers it.
                if (mc.player != null) {
                    holdKey(mc.options.keyUse);
                    mousematPhase       = MousematPhase.WAIT_FOR_SIGN;
                    delayTicksRemaining = 1;
                }
            }

            case WAIT_FOR_SIGN -> {
                // Release the use key now that ~100ms has passed.
                releaseKey(mc.options.keyUse);

                // Poll until the sign screen opens, then set a 500–1000ms delay before writing.
                if (!(mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen))
                    return; // not open yet — retry next tick

                mousematPhase       = MousematPhase.WRITE_SIGN;
                delayTicksRemaining = 10 + rng.nextInt(11); // 10–20 ticks = 500–1000ms
            }

            case WRITE_SIGN -> {
                // Sign has been on screen for 500–1000ms — now write and close.
                if (!(mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen signScreen)) {
                    abortMousemat("§cAutomatic Mousemat: sign screen closed unexpectedly.");
                    return;
                }

                // Write yaw on line 0, pitch on line 3 (last line).
                String yawStr   = String.valueOf(getBaseYaw());
                String pitchStr = String.valueOf(getBasePitch());

                try {
                    boolean written = false;
                    for (var f : net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
                            .class.getDeclaredFields()) {
                        if (f.getType() == String[].class) {
                            f.setAccessible(true);
                            String[] arr = (String[]) f.get(signScreen);
                            if (arr != null && arr.length == 4) {
                                arr[0] = yawStr;
                                arr[3] = pitchStr;
                                written = true;
                                break;
                            }
                        }
                    }
                    if (!written) {
                        abortMousemat("§cAutomatic Mousemat: could not write to sign fields.");
                        return;
                    }
                } catch (Exception e) {
                    abortMousemat("§cAutomatic Mousemat: reflection error — " + e.getMessage());
                    return;
                }

                // Close the screen the same way the Done button does.
                signScreen.onClose();
                mc.gui.setScreen(null);

                // Brief pause before attacking — 200–500ms.
                mousematPhase       = MousematPhase.WAIT_TO_ATTACK;
                delayTicksRemaining = 4 + rng.nextInt(7); // 4–10 ticks
            }

            case WAIT_TO_ATTACK -> {
                // Hold left-click for ~100ms (2 ticks) so the server registers it.
                if (mc.player != null) {
                    holdKey(mc.options.keyAttack);
                    mousematPhase       = MousematPhase.FINISH_ATTACK;
                    delayTicksRemaining = 1;
                }
            }

            case FINISH_ATTACK -> {
                // Release the attack key now that ~100ms has passed.
                if (mc.player != null) mc.player.swing(InteractionHand.MAIN_HAND);
                releaseKey(mc.options.keyAttack);
                mousematPhase = MousematPhase.SWITCH_TO_TOOL;
                delayTicksRemaining = 4;
            }

            case SWITCH_TO_TOOL -> {
                // Switch to the farming tool slot, then wait before handing off.
                if (mc.player != null && mousematFarmingToolSlot >= 0)
                    mc.player.getInventory().setSelectedSlot(mousematFarmingToolSlot);
                mousematPhase       = MousematPhase.DONE;
                delayTicksRemaining = 10 + rng.nextInt(6);
            }

            case DONE -> {
                boolean skipWarp     = mousematSkipWarp;
                boolean setSpawnMode = mousematSetSpawnMode;

                // Reset all sequence state.
                mousematPhase           = MousematPhase.IDLE;
                mousematSlot            = -1;
                mousematFarmingToolSlot = -1;
                mousematSkipWarp        = false;
                mousematSetSpawnMode    = false;

                if (setSpawnMode) {
                    // "Set Garden Spawn" path — send /setspawn, no macro start.
                    if (mc.player != null) {
                        mc.player.connection.sendCommand("setspawn");
                        Minecraft.getInstance().gui.setScreen(new AbsentScreen());
                    }
                } else if (!skipWarp) {
                    // Not reachable from start()/unpause() any more (they pre-warp or are in place),
                    // but kept so a future caller that wants warp-after-mousemat still works.
                    if (mc.player != null)
                        mc.player.connection.sendCommand("warp garden");
                    delayTicksRemaining = reactionDelayTicks();
                }
                // Otherwise the player is already in place: the normal tick loop resumes.
            }

            default -> mousematPhase = MousematPhase.IDLE;
        }
    }

    /** Sends a client-side chat message, resets sequence state, and stops the macro. */
    private void abortMousemat(String message) {
        if (mc.player != null)
            mc.player.sendSystemMessage(net.minecraft.network.chat.Component.literal(message));
        mousematPhase           = MousematPhase.IDLE;
        mousematSlot            = -1;
        mousematFarmingToolSlot = -1;
        mousematSkipWarp        = false;
        mousematSetSpawnMode    = false;
        MacroManager.stop();
    }

    // ── Settings helpers (live reads from WidgetManager) ─────────────────────

    @SuppressWarnings("unchecked")
    private <T extends Widget> T findWidget(Class<T> type, String widgetName, String sub) {
        for (Widget w : WidgetManager.WIDGETS) {
            if (w.getClass() == type
                    && w.getName().equals(widgetName)
                    && sub.equals(w.getSubCategory())) {
                return (T) w;
            }
        }
        return null;
    }

    private static float parseFloat(TextFieldWidget w, float fallback) {
        if (w == null) return fallback;
        try { return Float.parseFloat(w.getValue().trim()); }
        catch (NumberFormatException e) { return fallback; }
    }

    /** A random reaction time (ms → ticks) drawn from the "Reaction Time (ms)" range. Always ≥ 1 tick. */
    private int reactionDelayTicks() {
        float minMs = 50f, maxMs = 500f;
        if (w_reactionTime != null) {
            minMs = w_reactionTime.getMinValue();
            maxMs = w_reactionTime.getMaxValue();
        }
        float ms = minMs + rng.nextFloat() * (maxMs - minMs);
        return Math.max(1, Math.round(ms / 50f));
    }

    // ── Rotation (entirely player-defined) ────────────────────────────────────

    /** Yaw from the farm's "Yaw" field, normalized to (-180, 180]. */
    private float getBaseYaw() {
        return normalizeYaw(parseFloat(w_yaw, 0f));
    }

    /** Pitch from the farm's "Pitch" field, clamped to [-90, 90]. */
    private float getBasePitch() {
        return Math.max(-90f, Math.min(90f, parseFloat(w_pitch, 0f)));
    }

    private float normalizeYaw(float yaw) {
        while (yaw > 180f) yaw -= 360f;
        while (yaw <= -180f) yaw += 360f;
        return yaw;
    }

    // ── Waypoint markers ──────────────────────────────────────────────────────

    /** How many "wp_N" markers are currently registered, so they can be cleared. */
    private static int shownMiddle = 0;

    /**
     * Rebuilds the in-world markers for {@code crop}'s route.  Pass {@code null}
     * to remove them all.  The End marker is hidden for looping farms.
     */
    public static void refreshWaypoints(String crop) {
        WaypointRenderer.clear("start");
        WaypointRenderer.clear("end");
        for (int i = 0; i < shownMiddle; i++) WaypointRenderer.clear("wp_" + i);
        shownMiddle = 0;

        if (crop == null) return;
        RouteWidget w = WidgetManager.CROP_ROUTE.get(crop);
        if (w == null) return;

        Route r = w.route();
        if (r.start != null)
            WaypointRenderer.set("start", r.start.pos,
                    WaypointRenderer.R_GREEN, WaypointRenderer.G_GREEN, WaypointRenderer.B_GREEN);

        for (int i = 0; i < r.middle.size(); i++)
            WaypointRenderer.set("wp_" + i, r.middle.get(i).pos, 1.0f, 1.0f, 1.0f);
        shownMiddle = r.middle.size();

        if (!w.isLooping() && r.end != null)
            WaypointRenderer.set("end", r.end.pos,
                    WaypointRenderer.R_RED, WaypointRenderer.G_RED, WaypointRenderer.B_RED);
    }

    // ── Static position setters (GUI buttons + commands) ─────────────────────

    /** Converts a player position to the block position used for waypoints. */
    public static BlockPos posOf(double x, double y, double z) {
        return new BlockPos(Mth.floor(x), Mth.ceil(y), Mth.floor(z));
    }

    public static boolean setStartPos(String crop, double x, double y, double z) {
        RouteWidget w = WidgetManager.CROP_ROUTE.get(crop);
        if (w == null) return false;
        w.route().setStart(posOf(x, y, z));
        w.changed();
        return true;
    }

    public static boolean setEndPos(String crop, double x, double y, double z) {
        RouteWidget w = WidgetManager.CROP_ROUTE.get(crop);
        if (w == null) return false;
        w.route().setEnd(posOf(x, y, z));
        w.changed();
        return true;
    }

    public static boolean addWaypoint(String crop, double x, double y, double z) {
        RouteWidget w = WidgetManager.CROP_ROUTE.get(crop);
        if (w == null) return false;
        w.route().addWaypoint(posOf(x, y, z));
        w.changed();
        return true;
    }

    // ── HUD accessors ────────────────────────────────────────────────────────

    /** Returns the active Farming instance, or null if none is selected. */
    public static Farming getActive() { return activeInstance; }

    public String  getCropName()  { return cropName; }
    public boolean isPaused()     { return paused; }
    public long    getElapsedMs() {
        if (startTimeMs <= 0) return 0;
        long pauseAdjustment = (pauseStartMs != -1)
                ? pausedMs + (System.currentTimeMillis() - pauseStartMs)
                : pausedMs;
        return System.currentTimeMillis() - startTimeMs - pauseAdjustment;
    }
    public float   getYaw()   { return getBaseYaw(); }
    public float   getPitch() { return getBasePitch(); }

    /** The farm's name — the one the player gave it when creating it. */
    public String getFarmName() {
        return cropName;
    }

    /** The speed text the player entered (shown on the HUD), or "" if blank. */
    public String getSpeed() {
        return w_speed != null ? w_speed.getValue().trim() : "";
    }
}