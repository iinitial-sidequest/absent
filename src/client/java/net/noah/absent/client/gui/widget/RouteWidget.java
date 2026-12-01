package net.noah.absent.client.gui.widget;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.noah.absent.client.ConfigManager;
import net.noah.absent.client.category.Category;
import net.noah.absent.client.gui.Colors;
import net.noah.absent.client.gui.GuiUtil;
import net.noah.absent.client.macro.Farming;
import net.noah.absent.client.macro.Route;

import java.util.ArrayList;
import java.util.List;

import static net.noah.absent.client.gui.GuiUtil.playClickSound;

/**
 * Editable list of one crop's route (Start → waypoints → End).
 *
 * Each row shows the waypoint's coordinates, a ✕ remove button, and a strip of
 * input chips (W A S D ATK SPR JMP) — the inputs held from that waypoint until
 * the next one.
 *
 * Reordering: grab a middle waypoint by its grip (the dotted handle at the left
 * of the header) — or anywhere on its header — and drag it up or down.  A violet
 * line shows where it will land; release to drop.  Start and End are fixed.
 * Right-click a row's header to move that waypoint to your current position.
 *
 * Row heights depend only on the data (never on the widget width), so the
 * SettingsPanel can ask {@link #getHeight()} before bounds are assigned.
 * Persisted via the normal widget config path (Farming → Setup → &lt;crop&gt; → "route").
 */
public class RouteWidget extends Widget {

    private static final int PAD = 3, ROW_PAD = 3, ROW_GAP = 3;
    private static final int HEADER_H = 14, CHIP_H = 12, CHIP_GAP = 2;
    private static final int BTN = 11;
    private static final int EMPTY_H = 22;
    /** Mouse must travel this far (px) vertically before a press becomes a drag. */
    private static final int DRAG_THRESHOLD = 3;

    private static final int COLOR_END    = Colors.DANGER;
    private static final int COLOR_DELETE = 0xFFE07070;

    private static final String[] LEGACY_KEYS = {
            "startX", "startY", "startZ", "endX", "endY", "endZ", "corners",
            "Farm Direction", "Direction"
    };

    private static final Route.Input[] INPUTS = Route.Input.values();

    private enum Kind { START, MID, END }

    private record Row(Kind kind, int index, Route.Waypoint wp, int top) {
        int h() { return rowHeight(kind); }
        boolean hasInputs() { return kind != Kind.END; }
    }

    private final String crop;
    private final DropdownWidget farmType;
    private Route route = new Route();

    // ── Drag state ────────────────────────────────────────────────────────────
    /** Index (into route.middle) of the waypoint being dragged, or -1. */
    private int    dragIndex   = -1;
    /** True once the press has moved past the threshold. */
    private boolean dragActive = false;
    private double dragPressY  = 0;
    /** Where inside the row the mouse grabbed it, so the ghost doesn't jump. */
    private int    dragGrabDy  = 0;

    public RouteWidget(String name, Category category, String crop, DropdownWidget farmType) {
        super(name, category);
        this.crop     = crop;
        this.farmType = farmType;
    }

    public Route   route()     { return route; }
    public boolean isLooping() { return farmType != null && "Looping".equals(farmType.getCurrent()); }

    /** Call after any edit: refreshes the in-world markers and saves to disk. */
    public void changed() {
        Farming.refreshWaypoints(crop);
        ConfigManager.save();
    }

    // ── Layout ────────────────────────────────────────────────────────────────

    private static int rowHeight(Kind kind) {
        return ROW_PAD * 2 + HEADER_H + (kind != Kind.END ? 2 + CHIP_H : 0);
    }

    private List<Row> rows(int baseY) {
        List<Row> out = new ArrayList<>();
        int top = baseY + PAD;
        if (route.start != null) {
            out.add(new Row(Kind.START, 0, route.start, top));
            top += rowHeight(Kind.START) + ROW_GAP;
        }
        for (int i = 0; i < route.middle.size(); i++) {
            out.add(new Row(Kind.MID, i, route.middle.get(i), top));
            top += rowHeight(Kind.MID) + ROW_GAP;
        }
        if (!isLooping() && route.end != null)
            out.add(new Row(Kind.END, 0, route.end, top));
        return out;
    }

    @Override
    public int getHeight() {
        List<Row> rows = rows(0);
        if (rows.isEmpty()) return EMPTY_H;
        Row last = rows.get(rows.size() - 1);
        return last.top() + last.h() + PAD;
    }

    private int rowX()  { return x + PAD; }
    private int rowW()  { return width - PAD * 2; }

    private int btnX() { return rowX() + rowW() - 3 - BTN; }

    private int chipW(Font font, int k) { return font.width(INPUTS[k].label) + 6; }

    private int chipX(Font font, int k) {
        int cx = rowX() + 7;
        for (int i = 0; i < k; i++) cx += chipW(font, i) + CHIP_GAP;
        return cx;
    }

    private static boolean in(double mx, double my, int rx, int ry, int rw, int rh) {
        return mx >= rx && mx < rx + rw && my >= ry && my < ry + rh;
    }

    /** Top Y of the first middle row (valid only if there is a middle row). */
    private int firstMidTop() {
        int top = y + PAD;
        if (route.start != null) top += rowHeight(Kind.START) + ROW_GAP;
        return top;
    }

    /** Slot (0..middle.size()-1) the dragged row would drop into for the given mouse Y. */
    private int dropSlot(double mouseY) {
        int n = route.middle.size();
        if (n == 0) return 0;
        int stride = rowHeight(Kind.MID) + ROW_GAP;
        // Use the dragged row's centre so the line tracks what the user sees.
        double centre = mouseY - dragGrabDy + rowHeight(Kind.MID) / 2.0;
        int slot = (int) Math.floor((centre - firstMidTop()) / stride);
        return Math.max(0, Math.min(n - 1, slot));
    }

    // ── Rendering ─────────────────────────────────────────────────────────────

    @Override
    public void render(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        updateDrag(mouseY);
        renderRowBg(g, false, height);
        Font font = Minecraft.getInstance().font;

        List<Row> rows = rows(y);
        if (rows.isEmpty()) {
            g.text(font, "No waypoints yet", x + 6, y + height / 2 - font.lineHeight / 2,
                    Colors.TEXT_SECONDARY, false);
            return;
        }

        boolean dragging = dragIndex >= 0 && dragActive;
        for (Row r : rows) {
            // The dragged row is drawn last as a floating ghost; leave a hole where it was.
            if (dragging && r.kind() == Kind.MID && r.index() == dragIndex) {
                GuiUtil.fillRoundedBordered(g, rowX(), r.top(), rowW(), r.h(),
                        Colors.PAGE, Colors.BORDER_SOFT, 3);
                continue;
            }
            renderRow(g, font, r, r.top(), mouseX, mouseY, false);
        }

        if (dragging) {
            // Drop indicator: a violet line in the gap before / after the target slot.
            int slot   = dropSlot(mouseY);
            int stride = rowHeight(Kind.MID) + ROW_GAP;
            int lineY  = slot <= dragIndex
                    ? firstMidTop() + slot * stride - ROW_GAP / 2 - 1
                    : firstMidTop() + (slot + 1) * stride - ROW_GAP / 2 - 1;
            if (slot != dragIndex) g.fill(rowX() + 2, lineY, rowX() + rowW() - 2, lineY + 2, Colors.ACCENT_SOFT);

            // Floating ghost under the cursor, clamped to the middle-rows band.
            int minTop = firstMidTop();
            int maxTop = firstMidTop() + (route.middle.size() - 1) * stride;
            int ghostTop = (int) Math.max(minTop, Math.min(maxTop, mouseY - dragGrabDy));
            Row src = new Row(Kind.MID, dragIndex, route.middle.get(dragIndex), ghostTop);
            renderRow(g, font, src, ghostTop, mouseX, mouseY, true);
        }
    }

    private void renderRow(GuiGraphicsExtractor g, Font font, Row r, int top, int mouseX, int mouseY, boolean ghost) {
        int rx = rowX(), rw = rowW();
        boolean hovRow = !ghost && dragIndex < 0 && in(mouseX, mouseY, rx, top, rw, r.h());
        GuiUtil.fillRoundedBordered(g, rx, top, rw, r.h(),
                ghost ? Colors.ACCENT_ACTIVE_BG : (hovRow ? Colors.SURFACE : Colors.INSET),
                ghost ? Colors.ACCENT : (hovRow ? Colors.BORDER_HOVER : Colors.CARD_BORDER), 3);

        int accent = switch (r.kind()) {
            case START -> Colors.SUCCESS;
            case END   -> COLOR_END;
            default    -> Colors.TEXT_SECONDARY;
        };
        g.fill(rx + 1, top + 3, rx + 3, top + r.h() - 3, accent);

        // ── Header: grip, label, coordinates, delete ─────────────────────────
        int headerTop = top + ROW_PAD;
        int ty = headerTop + (HEADER_H - font.lineHeight) / 2 + 1;
        int tx = rx + 7;

        if (r.kind() == Kind.MID) {
            drawGrip(g, tx, headerTop + (HEADER_H - 8) / 2, ghost || hovRow ? Colors.ACCENT_SOFT : Colors.TEXT_SUBCATEGORY);
            tx += 8;
        }

        String label = switch (r.kind()) {
            case START -> "Start";
            case END   -> "End";
            default    -> "#" + (r.index() + 1);
        };
        g.text(font, label, tx, ty, Colors.TEXT_PRIMARY, false);

        BlockPos p = r.wp().pos;
        String coords = p.getX() + "," + p.getY() + "," + p.getZ();
        g.text(font, coords, tx + font.width(label) + 6, ty, Colors.TEXT_SECONDARY, false);

        int by = headerTop + (HEADER_H - BTN) / 2;
        drawDeleteButton(g, font, btnX(), by, !ghost, mouseX, mouseY);

        // ── Input chips ───────────────────────────────────────────────────────
        if (!r.hasInputs()) return;
        int cy = headerTop + HEADER_H + 2;
        for (int k = 0; k < INPUTS.length; k++) {
            int cx = chipX(font, k), cw = chipW(font, k);
            boolean on  = r.wp().inputs.contains(INPUTS[k]);
            boolean hov = !ghost && dragIndex < 0 && in(mouseX, mouseY, cx, cy, cw, CHIP_H);
            int bg = on ? (hov ? Colors.TOGGLE_ON_HOVER : Colors.TOGGLE_ON)
                    : (hov ? Colors.INPUT_FOCUSED   : Colors.INPUT_BG);
            fillRounded(g, cx, cy, cw, CHIP_H, bg, 3);
            int fg = on ? Colors.KNOB : (hov ? Colors.TEXT_PRIMARY : Colors.TEXT_SECONDARY);
            g.text(font, INPUTS[k].label, cx + 3, cy + (CHIP_H - font.lineHeight) / 2 + 1, fg, false);
        }
    }

    /** 2×3 grid of dots — the universal "drag me" affordance. */
    private void drawGrip(GuiGraphicsExtractor g, int gx, int gy, int color) {
        for (int col = 0; col < 2; col++)
            for (int row = 0; row < 3; row++)
                g.fill(gx + col * 3, gy + row * 3, gx + col * 3 + 2, gy + row * 3 + 2, color);
    }

    private void drawDeleteButton(GuiGraphicsExtractor g, Font font, int bx, int by,
                                  boolean enabled, int mouseX, int mouseY) {
        boolean hov = enabled && dragIndex < 0 && in(mouseX, mouseY, bx, by, BTN, BTN);
        fillRounded(g, bx, by, BTN, BTN, hov ? Colors.INPUT_FOCUSED : Colors.INPUT_BG, 3);
        int fg = hov ? COLOR_DELETE : Colors.TEXT_PRIMARY;
        String glyph = "✕";
        g.text(font, glyph, bx + (BTN - font.width(glyph)) / 2, by + (BTN - font.lineHeight) / 2 + 1, fg, false);
    }

    // ── Input ─────────────────────────────────────────────────────────────────

    @Override
    public void mouseClicked(MouseButtonEvent event, boolean bl) {
        int button = event.button();
        if (button != 0 && button != 1) return;

        double mx = event.x(), my = event.y();
        if (!in(mx, my, x, y, width, height)) return;

        Font font = Minecraft.getInstance().font;
        for (Row r : rows(y)) {
            if (my < r.top() || my >= r.top() + r.h()) continue;
            handleRowClick(font, r, mx, my, button);
            return;
        }
    }

    private void handleRowClick(Font font, Row r, double mx, double my, int button) {
        int headerTop = r.top() + ROW_PAD;
        int by = headerTop + (HEADER_H - BTN) / 2;

        if (button == 1) {
            // Right-click the header: move this waypoint to where the player is standing.
            if (my >= headerTop && my < headerTop + HEADER_H) {
                var player = Minecraft.getInstance().player;
                if (player != null) {
                    r.wp().pos = Farming.posOf(player.getX(), player.getY(), player.getZ());
                    playClickSound();
                    changed();
                }
            }
            return;
        }

        if (in(mx, my, btnX(), by, BTN, BTN)) {
            playClickSound();
            switch (r.kind()) {
                case START -> route.start = null;
                case END   -> route.end = null;
                default    -> route.middle.remove(r.index());
            }
            changed();
            return;
        }

        // Header press on a middle waypoint: arm a drag (it only activates after the mouse moves).
        if (r.kind() == Kind.MID && my >= headerTop && my < headerTop + HEADER_H) {
            dragIndex  = r.index();
            dragActive = false;
            dragPressY = my;
            dragGrabDy = (int) (my - r.top());
            return;
        }

        if (r.hasInputs()) {
            int cy = headerTop + HEADER_H + 2;
            for (int k = 0; k < INPUTS.length; k++) {
                if (in(mx, my, chipX(font, k), cy, chipW(font, k), CHIP_H)) {
                    toggle(r.wp(), INPUTS[k]);
                    return;
                }
            }
        }
    }

    @Override
    public void mouseReleased(MouseButtonEvent event) {
        if (event.button() != 0 || dragIndex < 0) return;

        int from = dragIndex;
        boolean wasDrag = dragActive;
        dragIndex  = -1;
        dragActive = false;
        if (!wasDrag) return;

        int to = dropSlot(event.y());
        if (to == from || from >= route.middle.size()) return;

        Route.Waypoint moved = route.middle.remove(from);
        route.middle.add(to, moved);
        playClickSound();
        changed();
    }

    /**
     * The screen doesn't forward mouse-move events to widgets, so an armed press is
     * promoted to an active drag from render(), using the live mouse Y once it has
     * moved enough (same technique the scrollbars use).
     */
    private void updateDrag(double mouseY) {
        if (dragIndex < 0 || dragActive) return;
        if (Math.abs(mouseY - dragPressY) >= DRAG_THRESHOLD) dragActive = true;
    }

    private void toggle(Route.Waypoint wp, Route.Input input) {
        playClickSound();
        if (!wp.inputs.remove(input)) {
            wp.inputs.add(input);
            Route.Input opp = opposite(input);   // holding W+S or A+D is a no-op, so keep them exclusive
            if (opp != null) wp.inputs.remove(opp);
        }
        changed();
    }

    private static Route.Input opposite(Route.Input in) {
        return switch (in) {
            case FORWARD  -> Route.Input.BACKWARD;
            case BACKWARD -> Route.Input.FORWARD;
            case LEFT     -> Route.Input.RIGHT;
            case RIGHT    -> Route.Input.LEFT;
            default       -> null;
        };
    }

    // ── Config ────────────────────────────────────────────────────────────────

    @Override
    public void saveToConfig(JsonObject json) {
        for (String legacy : LEGACY_KEYS) json.remove(legacy);
        json.add("route", route.toJson());
    }

    @Override
    public void loadFromConfig(JsonObject json) {
        if (json.has("route") && json.get("route").isJsonObject()) {
            route = Route.fromJson(json.getAsJsonObject("route"));
            return;
        }
        // Pre-route configs stored plain start/end coordinates; carry those over.
        Route migrated = new Route();
        BlockPos s = legacyPos(json, "start");
        BlockPos e = legacyPos(json, "end");
        if (s != null) migrated.setStart(s);
        if (e != null) migrated.setEnd(e);
        route = migrated;
    }

    private static BlockPos legacyPos(JsonObject json, String type) {
        if (!json.has(type + "X") || !json.has(type + "Y") || !json.has(type + "Z")) return null;
        return new BlockPos(json.get(type + "X").getAsInt(),
                json.get(type + "Y").getAsInt(),
                json.get(type + "Z").getAsInt());
    }

    @Override
    public void resetToDefault() { route = new Route(); dragIndex = -1; dragActive = false; }
}