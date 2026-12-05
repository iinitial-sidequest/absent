package net.noah.absent.client.macro.nav;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * A* over block positions with Baritone's movement set and costs (see {@link NavCosts}).
 *
 * A node is the block the player's feet are in. From each node the search tries:
 *  - TRAVERSE   one block forward
 *  - DIAGONAL   one block diagonally (both side blocks must be free, so no corner clipping)
 *  - ASCEND     forward and up one block (jump)
 *  - DESCEND    forward, then fall 1-3 blocks onto solid ground
 *  - PARKOUR    sprint-jump over a 1-2 block gap (2 only with a straight run-up)
 * Blocks in the way are not walls: digging through costs about a second of ticks plus a penalty, so the
 * search walks round when that is cheap and digs when it is not.
 *
 * The heuristic is Baritone's: straight and diagonal distance to the goal, 3.563 ticks per block.
 * If the goal cannot be reached within the node budget, the route to the best node found is returned
 * (marked incomplete) and the caller plans again from there.
 */
public final class AStar {

    private AStar() {}

    /** Limits where the search may go (keeps it near the lane). */
    public interface Bounds { boolean ok(int x, int y, int z); }

    public record Result(List<Step> steps, boolean complete) {}

    private static final class Node {
        final int x, y, z;
        double g, h, f;
        Node parent;
        MoveType move;
        boolean closed;
        Node(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    }

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** Pass as {@code gy} when the goal can be on any level. */
    public static final int ANY_Y = Integer.MIN_VALUE;

    public static Result find(NavWorld w, int sx, int sy, int sz, int gx, int gz,
                              boolean allowJumps, Bounds bounds, int maxNodes) {
        return find(w, sx, sy, sz, gx, gz, ANY_Y, allowJumps, bounds, maxNodes);
    }

    /**
     * Same, but the goal must be on level {@code gy} (the level the dig works at), so a route that dropped
     * into a pit climbs back out instead of stopping at the bottom.
     */
    public static Result find(NavWorld w, int sx, int sy, int sz, int gx, int gz, int gy,
                              boolean allowJumps, Bounds bounds, int maxNodes) {
        return find(w, sx, sy, sz, gx, gz, gy, JumpProfile.PLAIN, allowJumps, bounds, maxNodes);
    }

    /** Same, with what the player can jump and fall right now (Jump Boost raises both). */
    public static Result find(NavWorld w, int sx, int sy, int sz, int gx, int gz, int gy, JumpProfile jp,
                              boolean allowJumps, Bounds bounds, int maxNodes) {
        Map<Long, Node> nodes = new HashMap<>();
        PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> a.f != b.f ? Double.compare(a.f, b.f) : Double.compare(a.h, b.h));

        final int sy0 = sy;
        Node start = new Node(sx, sy, sz);
        start.h = heuristic(sx, sz, gx, gz) + vertical(sy, gy);
        start.f = start.h;
        nodes.put(BlockPos.asLong(sx, sy, sz), start);
        open.add(start);

        Node best = start;
        Node goal = null;
        int expanded = 0;

        while (!open.isEmpty() && expanded < maxNodes) {
            Node n = open.poll();
            if (n.closed) continue;
            n.closed = true;
            expanded++;

            if (Math.abs(n.x - gx) <= 1 && Math.abs(n.z - gz) <= 1 && (gy == ANY_Y || n.y == gy)) { goal = n; break; }
            if (n.h < best.h) best = n;

            for (int[] d : DIRS) {
                int dx = d[0], dz = d[1];

                // TRAVERSE
                {
                    int tx = n.x + dx, tz = n.z + dz;
                    double c = w.standingCost(tx, n.y, tz);
                    if (c != NavCosts.INF && bounds.ok(tx, n.y, tz))
                        relax(nodes, open, n, tx, n.y, tz, NavCosts.SPRINT + c, MoveType.TRAVERSE, gx, gz, gy);
                }

                // ASCEND
                if (allowJumps) {
                    int tx = n.x + dx, tz = n.z + dz;
                    double head = 0;
                    for (int rise = 1; rise <= jp.maxRise(); rise++) {
                        head += w.breakCost(n.x, n.y + 1 + rise, n.z);       // room over the start to jump that high
                        if (head == NavCosts.INF) break;
                        int ty = n.y + rise;
                        double c = w.standingCost(tx, ty, tz);
                        if (c != NavCosts.INF && bounds.ok(tx, ty, tz))
                            relax(nodes, open, n, tx, ty, tz,
                                    Math.max(NavCosts.WALK, NavCosts.JUMP_ONE) + NavCosts.JUMP_PENALTY
                                            + (rise - 1) * 2.0 + head + c,
                                    MoveType.ASCEND, gx, gz, gy);
                    }
                }

                // DESCEND
                {
                    int hx = n.x + dx, hz = n.z + dz;
                    double pass = w.passingCost(hx, n.y, hz);
                    int fall = pass == NavCosts.INF ? -1 : w.fallDistance(hx, n.y, hz, jp.maxFall());
                    if (fall >= 1) {
                        int ty = n.y - fall;
                        // never drop to a level the player cannot climb back from: that is how a detour ended in a pit
                        if (gy != ANY_Y && ty < Math.min(sy0, gy) - Math.max(1, jp.maxRise())) continue;
                        double land = fall == 1 ? w.standingCost(hx, ty, hz) : (w.standable(hx, ty, hz) ? 0 : NavCosts.INF);
                        if (land != NavCosts.INF && bounds.ok(hx, ty, hz))
                            relax(nodes, open, n, hx, ty, hz,
                                    NavCosts.WALK_OFF + Math.max(NavCosts.fall(fall), NavCosts.CENTER_AFTER_FALL) + pass + land,
                                    MoveType.DESCEND, gx, gz, gy);
                    }
                }

                // PARKOUR
                if (allowJumps) parkour(w, nodes, open, n, dx, dz, bounds, gx, gz, gy);
            }

            // DIAGONAL
            for (int i = 0; i < 4; i++) {
                int fx = n.x + DIRS[i][0], fz = n.z + DIRS[i][1];          // block ahead
                int rx = n.x + DIRS[rightOf(i)][0], rz = n.z + DIRS[rightOf(i)][1];   // block to the side
                int dx = DIRS[i][0] + DIRS[rightOf(i)][0];
                int dz = DIRS[i][1] + DIRS[rightOf(i)][1];
                if (!w.bodyFree(fx, n.y, fz) || !w.bodyFree(rx, n.y, rz)) continue;
                int tx = n.x + dx, tz = n.z + dz;
                if (!w.standable(tx, n.y, tz) || !bounds.ok(tx, n.y, tz)) continue;
                relax(nodes, open, n, tx, n.y, tz, NavCosts.SPRINT * Math.sqrt(2) + 0.001, MoveType.DIAGONAL, gx, gz, gy);
            }
        }

        Node end = goal != null ? goal : best;
        if (end == start) return null;                       // no progress at all
        List<Step> steps = new ArrayList<>();
        for (Node c = end; c != null; c = c.parent) steps.add(new Step(c.x, c.y, c.z, c.move));
        Collections.reverse(steps);
        return new Result(steps, goal != null);
    }

    private static int rightOf(int dirIndex) {
        // DIRS order: +x, -x, +z, -z. The right-hand neighbour of each, used for the four diagonals.
        return switch (dirIndex) { case 0 -> 2; case 1 -> 3; case 2 -> 1; default -> 0; };
    }

    private static void parkour(NavWorld w, Map<Long, Node> nodes, PriorityQueue<Node> open, Node n,
                                int dx, int dz, Bounds bounds, int gx, int gz, int gy) {
        // the start needs room to jump
        if (!w.passable(n.x, n.y + 2, n.z)) return;
        boolean runUp = n.parent != null && n.parent.y == n.y && n.parent.x == n.x - dx && n.parent.z == n.z - dz;

        for (int gap = 1; gap <= 2; gap++) {
            if (gap == 2 && !runUp) break;
            int tx = n.x + dx * (gap + 1), tz = n.z + dz * (gap + 1);
            boolean ok = true;
            for (int k = 1; k <= gap && ok; k++) {
                int cx = n.x + dx * k, cz = n.z + dz * k;
                // there must really be a gap, with room to fly through it and nothing harmful below
                if (w.floorOk(n.x + dx * k, n.y - 1, n.z + dz * k)) ok = false;
                else if (!w.bodyFree(cx, n.y, cz) || !w.passable(cx, n.y + 2, cz)) ok = false;
                else if ((w.flags(cx, n.y - 1, cz) & (NavWorld.HAZARD | NavWorld.LIQUID)) != 0
                        || (w.flags(cx, n.y - 2, cz) & (NavWorld.HAZARD | NavWorld.LIQUID)) != 0) ok = false;
            }
            if (!ok) continue;
            if (!w.standable(tx, n.y, tz) || !w.passable(tx, n.y + 2, tz) || !bounds.ok(tx, n.y, tz)) continue;
            double cost = NavCosts.JUMP_PENALTY + NavCosts.SPRINT * (gap + 1)
                    + (gap == 1 ? NavCosts.PARKOUR_RISK_1 : NavCosts.PARKOUR_RISK_2);
            relax(nodes, open, n, tx, n.y, tz, cost, MoveType.PARKOUR, gx, gz, gy);
        }
    }

    private static void relax(Map<Long, Node> nodes, PriorityQueue<Node> open, Node from,
                              int x, int y, int z, double cost, MoveType move, int gx, int gz, int gy) {
        long key = BlockPos.asLong(x, y, z);
        Node t = nodes.get(key);
        double g = from.g + cost;
        if (t == null) {
            t = new Node(x, y, z);
            t.h = heuristic(x, z, gx, gz) + vertical(y, gy);
            nodes.put(key, t);
        } else if (t.closed || g >= t.g) {
            return;
        }
        t.g = g;
        t.f = g + t.h;
        t.parent = from;
        t.move = move;
        open.add(t);
    }

    /** Levels still to climb or drop to reach the goal level, priced like a jump up (cheap, so it stays admissible). */
    private static double vertical(int y, int gy) {
        return gy == ANY_Y ? 0 : Math.abs(y - gy) * NavCosts.JUMP_ONE;
    }

    /** Baritone's goal heuristic: straight and diagonal distance, times ticks per block. */
    private static double heuristic(int x, int z, int gx, int gz) {
        int dx = Math.abs(x - gx), dz = Math.abs(z - gz);
        int diag = Math.min(dx, dz), straight = Math.max(dx, dz) - diag;
        return (diag * Math.sqrt(2) + straight) * NavCosts.HEURISTIC;
    }
}