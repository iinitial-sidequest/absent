package net.noah.absent.client.macro;

/**
 * Central controller for all macros.
 *
 * Responsibilities:
 *  - Owns the single active {@link Macro} instance and its lifecycle.
 *  - Maintains a three-state machine: STOPPED → RUNNING ↔ PAUSED.
 *  - Auto-pauses when the Absent menu opens and resumes when it closes.
 *  - Propagates per-tick execution to the running macro.
 *  - Exposes read-only state to the rest of the codebase (GUI, keybinds).
 *
 * Usage:
 *   MacroManager.selectMacro("Wheat", new FarmingMacro());  // register a macro
 *   MacroManager.start();                                   // start it
 *   MacroManager.toggleStartStop();                         // keybind handler
 *   MacroManager.tick();                                    // called each game tick
 */
public class MacroManager {

    // ── State machine ─────────────────────────────────────────────────────────

    public enum State { STOPPED, RUNNING, PAUSED }

    private static Macro  activeMacro  = null;
    private static String selectedName = null;
    private static State  state        = State.STOPPED;

    /**
     * True when the macro was running but got paused automatically because
     * the Absent menu was opened.  Prevents a manual resume from firing until
     * the menu closes.
     */
    private static boolean pausedByMenu = false;

    // ── Selection ─────────────────────────────────────────────────────────────

    /**
     * Register a macro as the one that will run when {@link #start()} is called.
     * If a different macro was running it is stopped first.
     *
     * @param name  Human-readable identifier (e.g. the crop name "Wheat").
     * @param macro {@link Macro} implementation to activate.
     */
    public static void selectMacro(String name, Macro macro) {
        if (name.equals(selectedName)) return; // already selected — no-op
        stop();
        selectedName = name;
        activeMacro  = macro;
        if (activeMacro instanceof Farming farming) farming.onSelected(name);
    }

    /**
     * Deselect the current macro without starting a new one.
     * Stops the macro if running, then clears all selection state.
     */
    public static void deselect() {
        stop();
        selectedName = null;
        activeMacro  = null;
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    /** Start the selected macro. Does nothing if already running or none selected. */
    public static void start() {
        if (activeMacro == null || state == State.RUNNING) return;
        state = State.RUNNING;
        activeMacro.start(selectedName);
    }

    /** Stop the active macro and reset to STOPPED. */
    public static void stop() {
        if (state == State.STOPPED) return;
        state        = State.STOPPED;
        pausedByMenu = false;
        if (activeMacro != null) activeMacro.stop();
    }

    /**
     * Toggle between STOPPED and RUNNING.
     * Bound to the start/stop keybind in {@code AbsentClient}.
     */
    public static void toggleStartStop() {
        if (state == State.STOPPED) start();
        else stop();
    }

    /**
     * Toggle between RUNNING and PAUSED.
     * Will not resume a macro that was paused by the menu.
     * Bound to the pause keybind in {@code AbsentClient}.
     */
    public static void togglePause() {
        if (state == State.RUNNING) {
            state = State.PAUSED;
            if (activeMacro != null) activeMacro.pause();
        } else if (state == State.PAUSED && !pausedByMenu) {
            state = State.RUNNING;
            if (activeMacro != null) activeMacro.unpause();
        }
    }

    // ── Menu hooks ────────────────────────────────────────────────────────────

    /**
     * Called by {@code AbsentScreen} when the menu is opened.
     * Pauses the macro so player input isn't accidentally blocked.
     */
    public static void onMenuOpen() {
        if (state == State.RUNNING) {
            state        = State.PAUSED;
            pausedByMenu = true;
            if (activeMacro != null) activeMacro.pause();
        }
    }

    /**
     * Called by {@code AbsentScreen} when the menu is closed.
     * Automatically resumes the macro if it was paused by the menu.
     */
    public static void onMenuClose() {
        if (pausedByMenu && state == State.PAUSED) {
            state = State.RUNNING;
            if (activeMacro != null) activeMacro.unpause();
        }
        pausedByMenu = false;
    }

    // ── Tick ──────────────────────────────────────────────────────────────────

    /**
     * Forward the current game tick to the active macro.
     * Must be called every client tick from {@code AbsentClient}.
     */
    public static void tick() {
        if (state == State.RUNNING && activeMacro != null) {
            activeMacro.tick();
        }
    }

    // ── Accessors ─────────────────────────────────────────────────────────────

    /** The name passed to {@link #selectMacro}, or {@code null} if none selected. */
    public static String getSelectedMacro() { return selectedName; }

    /** Current execution state. */
    public static State getState() { return state; }

    /** Convenience: true when state == RUNNING. */
    public static boolean isRunning() { return state == State.RUNNING; }

    /** Convenience: true when state == PAUSED. */
    public static boolean isPaused() { return state == State.PAUSED; }

    /**
     * True when the macro is paused specifically because the menu is open
     * (as opposed to a manual pause via keybind).
     */
    public static boolean isPausedByMenu() { return pausedByMenu; }
}