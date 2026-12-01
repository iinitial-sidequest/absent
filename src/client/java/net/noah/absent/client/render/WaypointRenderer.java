package net.noah.absent.client.render;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.AABB;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * World-space waypoint renderer for 26.2 — visible through walls.
 *
 * Why Gizmos?
 * -----------
 * 26.2 rewrote the render stack (RenderPipeline now takes DepthStencilState /
 * ColorTargetState, staged vertex buffers, ...).  Vanilla's {@code debugFilledBox}
 * render type is depth-tested, so boxes submitted through it are hidden by terrain.
 *
 * Vanilla's own debug-drawing API, {@link Gizmos}, already solves this:
 * {@code Gizmos.cuboid(aabb, style)} returns a properties object whose
 * {@code setAlwaysOnTop()} makes the shape ignore the depth buffer.  Vanilla owns
 * the pipeline, so there is no custom RenderPipeline / GameRenderer-close mixin to
 * maintain across versions.
 *
 * Gizmos are immediate-mode: they only live for the frame they are emitted in, so
 * {@link #emit()} runs every frame from {@code LevelRenderEvents.BEFORE_GIZMOS}.
 *
 * Each waypoint is drawn as a translucent filled box plus a solid outline so it
 * stays readable against any background.
 *
 * API
 * ---
 *   WaypointRenderer.set("start", pos, R_GREEN, G_GREEN, B_GREEN);
 *   WaypointRenderer.clear("start");
 *   WaypointRenderer.clearAll();
 */
public final class WaypointRenderer {

    private WaypointRenderer() {}

    // ── Preset colors ─────────────────────────────────────────────────────────

    public static final float R_GREEN  = 0.0f, G_GREEN  = 1.0f, B_GREEN  = 0.0f;
    public static final float R_RED    = 1.0f, G_RED    = 0.0f, B_RED    = 0.0f;
    public static final float R_YELLOW = 1.0f, G_YELLOW = 1.0f, B_YELLOW = 0.0f;
    public static final float R_CYAN   = 0.0f, G_CYAN   = 1.0f, B_CYAN   = 1.0f;

    private static final float FILL_ALPHA    = 0.35f;
    private static final float OUTLINE_ALPHA = 1.0f;

    // ── Waypoint storage ──────────────────────────────────────────────────────

    private record Waypoint(BlockPos pos, int fill, int outline) {}

    /** Insertion-ordered so render order is stable. */
    private static final Map<String, Waypoint> waypoints = new LinkedHashMap<>();

    /** Driven by the "Start/End Waypoints" GUI toggle. */
    private static boolean enabled = true;

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Register or update a named waypoint.
     *
     * @param id  Unique name, e.g. "start", "end", "pause".
     * @param pos Block position in world space.  Pass {@code null} to remove.
     */
    public static void set(String id, BlockPos pos, float r, float g, float b) {
        if (pos == null) { waypoints.remove(id); return; }
        waypoints.put(id, new Waypoint(pos,
                ARGB.colorFromFloat(FILL_ALPHA, r, g, b),
                ARGB.colorFromFloat(OUTLINE_ALPHA, r, g, b)));
    }

    public static void clear(String id) { waypoints.remove(id); }

    public static void clearAll() { waypoints.clear(); }

    public static void setEnabled(boolean value) { enabled = value; }

    public static boolean isEnabled() { return enabled; }

    // ── Registration ──────────────────────────────────────────────────────────

    /** Call once from {@code AbsentClient#onInitializeClient}. */
    public static void register() {
        LevelRenderEvents.BEFORE_GIZMOS.register(context -> emit());
    }

    // ── Per-frame emission ────────────────────────────────────────────────────

    private static void emit() {
        if (!enabled || waypoints.isEmpty()) return;

        for (Waypoint wp : waypoints.values()) {
            AABB box = new AABB(wp.pos());   // the 1x1x1 block at pos

            Gizmos.cuboid(box, GizmoStyle.fill(wp.fill())).setAlwaysOnTop();
            Gizmos.cuboid(box, GizmoStyle.stroke(wp.outline())).setAlwaysOnTop();
        }
    }
}