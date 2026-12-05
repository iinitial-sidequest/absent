package net.noah.absent.client.macro;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.noah.absent.client.macro.mining.AimMath;
import net.noah.absent.client.macro.nav.Unminable;

import java.util.ArrayList;
import java.util.List;

/**
 * Looks at the blocks ahead of the dig and finds a safe way around trouble.
 *
 * The lane is a straight line; the planner works on a grid laid along it: the player's own row plus ROWS rows
 * ahead, and a number of columns either side of the lane. Each cell is the column of blocks the player would
 * stand in:
 *  - impassable: lava, magma, fire, cactus and similar, unbreakable blocks (bedrock, barriers), or no floor
 *    within three blocks below (a drop, pit or gap)
 *  - passable at a small price: solid blocks that will simply be mined, water
 *  - free: air with a floor
 *
 * A shortest-path search (dynamic programming) finds the cheapest route through the grid. A route may move one
 * column per row while going forward AND walk sideways along a row, so it can go round a gap that starts right
 * in front of the player. Costs: sideways steps, drifting off the lane, passing next to a hazard, and walking
 * sideways through solid blocks (that cannot be mined from the side).
 *
 * The search first uses the Max Detour width; if every route is blocked it retries much wider before
 * giving up. The result is:
 *  - {@link #offset()}: the lateral offset of the route a few rows ahead, which the lane keeper follows
 *    (0 with no trouble = the plain lane);
 *  - {@link #sideStepDir()}: -1 / +1 when the way forward is blocked right in front of the player and the
 *    route starts with a side step, so the macro should strafe sideways (no W) until it is clear;
 *  - {@link #blockedForMs()}: counts up only when no route exists at any width.
 */
public final class PathPlanner {

    private static final int ROWS = 12;
    /** The lateral offset is taken from the route this many rows ahead. */
    private static final int LOOK_ROW = 4;
    private static final int WIDE_MAX = 12;
    private static final float MINE_COST = 0.05f;
    private static final float WATER_COST = 2.0f;
    private static final float SHIFT_COST = 0.3f;
    private static final float OFF_LANE_COST = 0.05f;
    private static final float EDGE_PENALTY = 0.8f;
    private static final float SIDE_SOLID_PENALTY = 1.5f;
    private static final float INF = Float.POSITIVE_INFINITY;
    /** A drop (no floor) within this many rows ahead, in the player's own path, counts as "drop ahead". */
    private static final int DROP_ROWS = 4;
    /** Extra price next to a drop: the player is not crouching while detouring, so keep well clear of the edge. */
    private static final float DROP_EDGE_PENALTY = 2.0f;
    /** The route point to walk toward is the first one at least this far from the player (blocks). */
    private static final double CARROT_DIST = 3.0;

    private double offset;
    private int sideStep;
    private long blockedSince = -1;
    private boolean dropAhead;
    private boolean troubleAhead;
    private boolean hasCarrot;
    private double carrotX, carrotZ;
    /** Set by {@link #cellCost}: the last cell was rejected only because it has no floor. */
    private boolean lastDrop;

    public void reset() { offset = 0; sideStep = 0; blockedSince = -1; dropAhead = false; troubleAhead = false; hasCarrot = false; }

    /**
     * True when something the dig cannot simply tunnel through is within 4 blocks ahead in the player's own
     * path: a drop or gap (no floor), lava and other hazards, or unbreakable blocks.
     */
    public boolean troubleAhead() { return troubleAhead || blockedSince >= 0; }

    /** True when there is a drop (no floor) within 4 blocks ahead in the player's own path. */
    public boolean dropAhead() { return dropAhead; }

    /** World X/Z of the point on the planned route to walk toward, or null when there is none. */
    public double[] carrot() { return hasCarrot ? new double[]{carrotX, carrotZ} : null; }

    /** Smoothed lateral offset of the planned line, in blocks (positive = right of the lane). */
    public double offset() { return offset; }

    /** -1 = strafe left, +1 = strafe right, 0 = keep going forward. */
    public int sideStepDir() { return sideStep; }

    /** How long every route has been blocked, 0 if there is a way through. */
    public long blockedForMs() { return blockedSince < 0 ? 0 : System.currentTimeMillis() - blockedSince; }

    private static final class Plan {
        double targetOffset;
        int sideStep;
        boolean hasCarrot;
        double carrotX, carrotZ;
    }

    /** Re-plans. Cheap enough to call every tick. */
    public void update(ClientLevel lv, LocalPlayer p, double startX, double startZ, double laneYaw, int maxDetour) {
        int narrow = Math.max(1, maxDetour);
        Plan plan = plan(lv, p, startX, startZ, laneYaw, narrow);
        if (plan == null) plan = plan(lv, p, startX, startZ, laneYaw, Math.min(WIDE_MAX, Math.max(narrow * 3, 8)));
        if (plan == null) {                          // no way through at any width
            sideStep = 0;
            hasCarrot = false;
            if (blockedSince < 0) blockedSince = System.currentTimeMillis();
            return;
        }
        blockedSince = -1;
        sideStep = plan.sideStep;
        hasCarrot = plan.hasCarrot;
        carrotX = plan.carrotX;
        carrotZ = plan.carrotZ;
        offset += (plan.targetOffset - offset) * 0.12;
    }

    private Plan plan(ClientLevel lv, LocalPlayer p, double startX, double startZ, double laneYaw, int side) {
        int cols = side * 2 + 1;
        double[] fwd = AimMath.laneForward(laneYaw);
        double[] right = AimMath.laneRight(laneYaw);
        double relX = p.getX() - startX, relZ = p.getZ() - startZ;
        double along = relX * fwd[0] + relZ * fwd[1];
        double cross = relX * right[0] + relZ * right[1];
        int by = Mth.floor(p.getY() + 0.01);

        // ── cell costs (row 0 is the player's own row) ────────────────────────
        float[][] cost = new float[ROWS + 1][cols];
        boolean[][] drop = new boolean[ROWS + 1][cols];
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int r = 0; r <= ROWS; r++) {
            double s = along + r;
            for (int i = 0; i < cols; i++) {
                int c = i - side;
                int bx = Mth.floor(startX + fwd[0] * s + right[0] * c);
                int bz = Mth.floor(startZ + fwd[1] * s + right[1] * c);
                cost[r][i] = cellCost(lv, m, bx, by, bz);
                drop[r][i] = lastDrop;
            }
        }

        // a drop in the player's own path (their column and the two beside it) within DROP_ROWS rows
        int pc = Mth.clamp((int) Math.round(cross) + side, 0, cols - 1);
        boolean dropNear = false;
        for (int r = 1; r <= DROP_ROWS && !dropNear; r++)
            for (int i = Math.max(0, pc - 1); i <= Math.min(cols - 1, pc + 1); i++)
                if (drop[r][i]) { dropNear = true; break; }
        dropAhead = dropNear;
        boolean troubleNear = false;
        for (int r = 1; r <= DROP_ROWS && !troubleNear; r++)
            for (int i = Math.max(0, pc - 1); i <= Math.min(cols - 1, pc + 1); i++)
                if (cost[r][i] == INF) { troubleNear = true; break; }
        troubleAhead = troubleNear;

        // keep a margin: cells next to an impassable cell cost extra
        float[][] fin = new float[ROWS + 1][cols];
        for (int r = 0; r <= ROWS; r++) System.arraycopy(cost[r], 0, fin[r], 0, cols);
        for (int r = 0; r <= ROWS; r++) {
            for (int i = 0; i < cols; i++) {
                if (cost[r][i] != INF) continue;
                float pen = drop[r][i] ? DROP_EDGE_PENALTY : EDGE_PENALTY;
                if (r > 0    && cost[r - 1][i] != INF) fin[r - 1][i] += pen;
                if (r < ROWS && cost[r + 1][i] != INF) fin[r + 1][i] += pen;
                if (i > 0        && cost[r][i - 1] != INF) fin[r][i - 1] += pen;
                if (i < cols - 1 && cost[r][i + 1] != INF) fin[r][i + 1] += pen;
            }
        }

        // ── cheapest route: forward (one column per row at most) and sideways within a row ──
        float[][] best = new float[ROWS + 1][cols];
        int[][] prev = new int[ROWS + 1][cols];
        boolean[][] same = new boolean[ROWS + 1][cols];     // reached by a sideways step in its own row
        for (float[] row : best) java.util.Arrays.fill(row, INF);
        int c0 = Mth.clamp((int) Math.round(cross) + side, 0, cols - 1);
        best[0][c0] = 0;
        relaxRow(best, prev, same, fin, cost, 0, cols, side);
        for (int r = 1; r <= ROWS; r++) {
            for (int i = 0; i < cols; i++) {
                if (fin[r][i] == INF) continue;
                int lane = i - side;
                for (int j = Math.max(0, i - 1); j <= Math.min(cols - 1, i + 1); j++) {
                    if (best[r - 1][j] == INF) continue;
                    float v = best[r - 1][j] + fin[r][i] + SHIFT_COST * Math.abs(i - j) + OFF_LANE_COST * lane * lane;
                    if (v < best[r][i]) { best[r][i] = v; prev[r][i] = j; same[r][i] = false; }
                }
            }
            relaxRow(best, prev, same, fin, cost, r, cols, side);
        }

        int end = -1;
        float bestCost = INF;
        for (int i = 0; i < cols; i++) {
            if (best[ROWS][i] < bestCost) { bestCost = best[ROWS][i]; end = i; }
        }
        if (end < 0) return null;

        // ── read the route back, start to end ─────────────────────────────────
        List<int[]> path = new ArrayList<>();
        int r = ROWS, i = end;
        while (true) {
            path.add(new int[]{r, i});
            if (r == 0 && i == c0 && !same[0][i]) break;
            if (same[r][i]) { i = prev[r][i]; } else { i = prev[r][i]; r--; }
            if (path.size() > (ROWS + 1) * cols + 4) break;                 // cannot happen; safety net
        }
        java.util.Collections.reverse(path);

        int lookCol = c0, nearCol = c0;
        for (int[] node : path) {
            if (node[0] == LOOK_ROW) lookCol = node[1];        // ends on the last node of that row
            if (node[0] <= 1) nearCol = node[1];               // where the route stands after rows 0 and 1
        }

        Plan out = new Plan();
        out.targetOffset = lookCol - side;

        // The point to walk toward: the first spot on the route at least CARROT_DIST away (else the last one).
        int[] carrotNode = path.get(path.size() - 1);
        for (int[] node : path) {
            double lat = (node[1] - side) - cross;
            if (Math.hypot(node[0], lat) >= CARROT_DIST) { carrotNode = node; break; }
        }
        double cs = along + carrotNode[0];
        int cc = carrotNode[1] - side;
        out.hasCarrot = true;
        out.carrotX = startX + fwd[0] * cs + right[0] * cc;
        out.carrotZ = startZ + fwd[1] * cs + right[1] * cc;
        // Side-step when the cell straight ahead is blocked, or the route wants two or more columns at once.
        boolean blockedAhead = cost[1][c0] == INF;
        if (nearCol != c0 && (blockedAhead || Math.abs(nearCol - c0) >= 2)) {
            double toGo = (nearCol - side) - cross;
            if (Math.abs(toGo) > 0.4) out.sideStep = toGo > 0 ? 1 : -1;
        }
        return out;
    }

    /** Lets a route walk sideways along row {@code r}, left to right and back. */
    private static void relaxRow(float[][] best, int[][] prev, boolean[][] same, float[][] fin, float[][] cost,
                                 int r, int cols, int side) {
        for (int i = 1; i < cols; i++) step(best, prev, same, fin, cost, r, i - 1, i, side);
        for (int i = cols - 2; i >= 0; i--) step(best, prev, same, fin, cost, r, i + 1, i, side);
    }

    private static void step(float[][] best, int[][] prev, boolean[][] same, float[][] fin, float[][] cost,
                             int r, int from, int to, int side) {
        if (best[r][from] == INF || fin[r][to] == INF) return;
        int lane = to - side;
        // walking sideways cannot mine, so a cell with solid blocks in it is a poor place to step into
        float pen = SHIFT_COST + (cost[r][to] > 0.001f ? SIDE_SOLID_PENALTY : 0f);
        float v = best[r][from] + pen + fin[r][to] + OFF_LANE_COST * lane * lane;
        if (v < best[r][to]) { best[r][to] = v; prev[r][to] = from; same[r][to] = true; }
    }

    // ── one cell ──────────────────────────────────────────────────────────────

    /** Price of standing in the column at (x, y, z), or INF when it cannot be crossed safely. */
    private float cellCost(ClientLevel lv, BlockPos.MutableBlockPos m, int x, int y, int z) {
        lastDrop = false;
        float cost = 0;

        // the two blocks the body occupies
        for (int dy = 0; dy <= 1; dy++) {
            m.set(x, y + dy, z);
            BlockState st = lv.getBlockState(m);
            if (isHazard(st)) return INF;
            if (st.getFluidState().is(FluidTags.WATER)) { cost += WATER_COST; continue; }
            if (!st.getCollisionShape(lv, m).isEmpty()) {
                if (st.getDestroySpeed(lv, m) < 0) return INF;      // bedrock, barrier: cannot be dug through
                if (Unminable.refused(x, y + dy, z, st)) return INF; // glass, dirt...: attacked before and it never broke
                cost += MINE_COST;
            }
        }

        // a floor within three blocks below, and nothing harmful as the floor
        boolean support = false;
        for (int dy = 1; dy <= 3; dy++) {
            m.set(x, y - dy, z);
            BlockState st = lv.getBlockState(m);
            if (isHazard(st)) return INF;
            if (!st.getCollisionShape(lv, m).isEmpty() || st.getFluidState().is(FluidTags.WATER)) { support = true; break; }
        }
        if (!support) { lastDrop = true; return INF; }
        return cost;
    }

    /** Things that hurt: lava, magma, fire, cactus, berry bushes. */
    public static boolean isHazard(BlockState st) {
        return st.getFluidState().is(FluidTags.LAVA)
                || st.is(Blocks.LAVA) || st.is(Blocks.MAGMA_BLOCK)
                || st.is(Blocks.FIRE) || st.is(Blocks.SOUL_FIRE)
                || st.is(Blocks.CACTUS) || st.is(Blocks.SWEET_BERRY_BUSH)
                || st.is(Blocks.CAMPFIRE) || st.is(Blocks.SOUL_CAMPFIRE);
    }
}