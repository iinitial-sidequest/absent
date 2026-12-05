package net.noah.absent.client.macro.nav;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.noah.absent.client.macro.mining.AimMath;
import net.noah.absent.client.macro.mining.Humanizer;

import java.util.List;
import java.util.Random;

/**
 * Walks a route the way a player would. Every tick it works out what the player is doing (which step of the
 * route, how far through it) and fills in the inputs for that tick; the caller presses the keys and moves the
 * camera toward {@link #lookYaw} / {@link #lookPitch}.
 *
 * Camera: the view goes to where the player is heading, not to the very next block. On flat ground it looks at
 * the ground a few blocks along the route (a few degrees down, like a person watching their footing); before a
 * jump or a drop it looks at the landing spot. Aim points move around a little inside each block. How fast the
 * view turns depends on how far it has to go (bigger turns take longer), via {@link #lookTau}.
 *
 * Movement, per step type (as Baritone / Azalea do):
 *  - TRAVERSE / DIAGONAL: face the next block, hold W, sprint when the view is on target.
 *  - ASCEND:  walk at the block and jump when lined up and close.
 *  - DESCEND: walk off the edge toward a point just beyond the next block, so the player does not spin in the air.
 *  - PARKOUR: sprint straight at the gap and jump from the edge.
 *  - Blocks in the way are dug: the view goes to the block, attack is held, and the player waits until it is gone.
 * There is no crouching.
 */
public final class PathExecutor {

    public enum Status { RUNNING, DONE, FAILED }

    // ── Outputs for this tick ─────────────────────────────────────────────────
    public boolean forward, sprint, jump, attack;
    /** Crouch while an edge is next to the player or the next block, so the walk cannot slip off it. */
    public boolean sneak;
    /** True while the current step deliberately leaves the ground (a drop or a jump across a gap). */
    public boolean leaving;
    /** Strafe and back keys. Flat steps are walked with W plus A/D (see {@link #laneYaw}), not by turning to face every block. */
    public boolean left, right, back;
    /**
     * The lane heading. When set, flat steps keep the view near it (it leans toward the way the route goes, but
     * not all the way) and the rest of the direction change is covered by strafing, as in the recording:
     * W ~78% of a detour, A/D on ~22% of ticks, view turning < 1 deg per tick. NaN = face every step (old behaviour).
     */
    public double laneYaw = Double.NaN;
    private static final double LEAN_DEG = 38, LEAN_EDGE_DEG = 30;
    private long nextTapAt, tapUntil;
    private int tapDir;
    public double lookYaw, lookPitch, lookTau = 0.05;
    public String failReason = "";

    private final List<Step> path;
    private final Random rnd;
    private int idx = 0;                       // the route node the player has reached
    private long lastProgress;
    private int jitterFor = -1;
    private double jx, jz;
    private long mineKey = Long.MIN_VALUE;
    private long mineSince;

    public PathExecutor(List<Step> path, Random rnd, long now) {
        this.path = path;
        this.rnd = rnd;
        this.lastProgress = now;
    }

    /** True if the route this was built from reached its goal (the caller knows; kept for symmetry). */
    public int remaining() { return path.size() - 1 - idx; }

    public Status tick(LocalPlayer p, ClientLevel lv, long now) {
        forward = sprint = jump = attack = sneak = left = right = back = false;
        leaving = false;
        int last = path.size() - 1;
        if (last < 1) return Status.DONE;

        NavWorld w = new NavWorld(lv);
        double px = p.getX(), py = p.getY(), pz = p.getZ();
        int bx = Mth.floor(px), by = Mth.floor(py + 0.01), bz = Mth.floor(pz);
        boolean ground = p.onGround();

        // progress: the player may have skipped ahead a node or two
        for (int j = Math.min(last, idx + 4); j > idx; j--) {
            if (reached(path.get(j), bx, by, bz, py, ground)) { idx = j; lastProgress = now; mineKey = Long.MIN_VALUE; break; }
        }
        if (idx >= last) return Status.DONE;

        Step from = path.get(idx), to = path.get(idx + 1);
        if (jitterFor != idx) {
            jitterFor = idx;
            jx = (rnd.nextDouble() - 0.5) * 0.4;
            jz = (rnd.nextDouble() - 0.5) * 0.4;
        }

        // lost the route: wandered off it or fell below it
        double off = distToSegment(px, pz, from.x() + 0.5, from.z() + 0.5, to.x() + 0.5, to.z() + 0.5);
        if (off > 2.0 || py < Math.min(from.y(), to.y()) - 1.2) return fail("left the route");
        if (now - lastProgress > 3000) return fail("no progress");

        Vec3 eye = p.getEyePosition();

        // ── dig whatever is in the way ───────────────────────────────────────
        for (int[] c : digCells(from, to)) {
            byte f = w.flags(c[0], c[1], c[2]);
            if ((f & NavWorld.PASS) != 0) continue;
            if ((f & (NavWorld.UNBREAK | NavWorld.HAZARD | NavWorld.LIQUID)) != 0) return fail("blocked by something that cannot be dug");
            double cx = c[0] + 0.5, cy = c[1] + 0.5, cz = c[2] + 0.5;
            if (eye.distanceTo(new Vec3(cx, cy, cz)) > 4.5) continue;
            long key = ((long) c[0] * 73856093L) ^ ((long) c[1] * 19349663L) ^ ((long) c[2] * 83492791L);
            if (key != mineKey) { mineKey = key; mineSince = now; }
            if (now - mineSince > 5000) return fail("could not break a block");
            lastProgress = now;
            aimAt(p, eye, cx, cy, cz, -90, 90);
            attack = true;
            return Status.RUNNING;
        }
        mineKey = Long.MIN_VALUE;

        // ── where to look ────────────────────────────────────────────────────
        MoveType mt = to.move();
        leaving = mt == MoveType.DESCEND || mt == MoveType.PARKOUR;
        boolean flat = mt == MoveType.TRAVERSE || mt == MoveType.DIAGONAL;
        // The player walks where the view points, so the view must follow the route, not a far-off spot: staring at
        // a distant target cuts corners and walks off ledges. Near an edge it looks at the very next block, and it
        // keeps a level gaze (like the recording) instead of staring at the ground.
        boolean edge = edgeNear(w, bx, by, bz, to);
        double ax, ay, az;
        double minPitch, maxPitch;
        if (flat) {
            int k = idx + 1;
            while (!edge && k < last && k < idx + 2) {
                MoveType nm = path.get(k + 1).move();
                if (nm == MoveType.TRAVERSE || nm == MoveType.DIAGONAL) k++; else break;
            }
            Step c = path.get(k);
            double j = edge ? 0 : 1;
            ax = c.x() + 0.5 + jx * j; ay = c.y() + 1.6; az = c.z() + 0.5 + jz * j;
            minPitch = -6; maxPitch = 8;
        } else if (mt == MoveType.DESCEND) {
            ax = from.x() + 0.5 + (to.x() - from.x()) * 1.5;
            az = from.z() + 0.5 + (to.z() - from.z()) * 1.5;
            ay = to.y() + 1.6;
            minPitch = 0; maxPitch = 14;
        } else {
            ax = to.x() + 0.5 + jx * 0.5; ay = to.y() + 1.6; az = to.z() + 0.5 + jz * 0.5;
            minPitch = -10; maxPitch = 10;
        }
        aimAt(p, eye, ax, ay, az, minPitch, maxPitch);

        // ── inputs ───────────────────────────────────────────────────────────
        double yawErr = Math.abs(AimMath.wrap(lookYaw - p.getYRot()));
        sneak = edge && mt != MoveType.DESCEND && mt != MoveType.PARKOUR;
        forward = yawErr < (mt == MoveType.PARKOUR ? 15 : edge ? 20 : 50);
        // The recorded player almost never sprints (0.2% of ticks); only a parkour jump needs it.
        sprint = forward && mt == MoveType.PARKOUR && yawErr < 25 && !p.isInWater();

        if (flat && !Double.isNaN(laneYaw)) {
            // Keep the view near the lane and walk toward the next block with W plus A/D.
            double lean = edge ? LEAN_EDGE_DEG : LEAN_DEG;
            lookYaw = laneYaw + Humanizer.clamp(AimMath.wrap(lookYaw - laneYaw), -lean, lean);
            double err = Math.hypot(AimMath.wrap(lookYaw - p.getYRot()), lookPitch - p.getXRot());
            lookTau = Humanizer.clamp(0.03 + 0.0004 * err, 0.03, 0.08);

            double mvx = to.x() + 0.5 + jx * (edge ? 0 : 0.5) - px, mvz = to.z() + 0.5 + jz * (edge ? 0 : 0.5) - pz;
            double dist = Math.hypot(mvx, mvz);
            sprint = false;
            if (dist > 0.2) {
                double rel = Math.toRadians(AimMath.wrap(AimMath.yawTo(mvx, mvz) - p.getYRot()));   // + = target is to the right
                double fwdC = Math.cos(rel), rightC = Math.sin(rel);
                forward = fwdC > 0.25;
                back = fwdC < -0.6;
                right = rightC > 0.30;
                left = rightC < -0.30;
            }
            // A person's hands are never perfectly still: a short A or D tap now and then (not near an edge).
            if (!edge && forward) {
                if (now >= nextTapAt) {
                    tapDir = rnd.nextBoolean() ? 1 : -1;
                    tapUntil = now + 80 + rnd.nextInt(150);
                    nextTapAt = now + 600 + rnd.nextInt(1000);
                }
                if (now < tapUntil && !left && !right) { left = tapDir < 0; right = tapDir > 0; }
            }
        }

        double tx = to.x() + 0.5, tz = to.z() + 0.5;
        Vec3 vel = p.getDeltaMovement();

        if (mt == MoveType.ASCEND) {
            double dxs = to.x() - from.x(), dzs = to.z() - from.z();
            double flatDist = Math.abs(dxs) * (tx - px) * Math.signum(dxs) + Math.abs(dzs) * (tz - pz) * Math.signum(dzs);
            double side = Math.abs(dzs) * Math.abs(tx - px) + Math.abs(dxs) * Math.abs(tz - pz);
            double lateralVel = Math.abs(dxs) * vel.z + Math.abs(dzs) * vel.x;
            if (ground && bx == from.x() && bz == from.z() && flatDist <= 1.2 && side <= 0.35
                    && Math.abs(lateralVel) <= 0.1 && to.y() - py > 0.5 && forward)
                jump = true;
        } else if (mt == MoveType.PARKOUR) {
            double ux = Integer.signum(to.x() - from.x()), uz = Integer.signum(to.z() - from.z());
            double along = ux * (px - (from.x() + 0.5)) + uz * (pz - (from.z() + 0.5));
            if (ground && bx == from.x() && bz == from.z() && along >= 0.42 && forward) jump = true;
            if (!ground) { forward = true; sprint = true; }          // keep the speed while in the air
        }
        return Status.RUNNING;
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    /**
     * True when a hole (a column with nothing to stand on) touches the player's block or the next block, on the
     * level they are walking at. There the walk crouches, which cannot slip off an edge.
     */
    private static boolean edgeNear(NavWorld w, int bx, int by, int bz, Step to) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (hole(w, bx + dx, by, bz + dz) || hole(w, to.x() + dx, to.y(), to.z() + dz)) return true;
            }
        }
        return false;
    }

    private static boolean hole(NavWorld w, int x, int y, int z) {
        return w.passable(x, y, z) && w.passable(x, y + 1, z) && !w.floorOk(x, y - 1, z);
    }

    private Status fail(String why) { failReason = why; return Status.FAILED; }

    private static boolean reached(Step s, int bx, int by, int bz, double py, boolean ground) {
        if (bx != s.x() || bz != s.z()) return false;
        return switch (s.move()) {
            case DESCEND -> py - s.y() < 0.6;
            case ASCEND, PARKOUR -> ground && Math.abs(py - s.y()) < 0.4;
            default -> by == s.y();
        };
    }

    /** Blocks that must be cleared to make this step, in the order a player digs them (head height first). */
    private static int[][] digCells(Step from, Step to) {
        return switch (to.move()) {
            case ASCEND -> {
                // headroom over the start for the whole climb (a Jump Boost climb is more than one block), then the target
                int rise = Math.max(1, to.y() - from.y());
                int[][] cells = new int[rise + 2][];
                for (int r = 0; r < rise; r++) cells[r] = new int[]{from.x(), from.y() + 2 + r, from.z()};
                cells[rise] = new int[]{to.x(), to.y() + 1, to.z()};
                cells[rise + 1] = new int[]{to.x(), to.y(), to.z()};
                yield cells;
            }
            case DESCEND -> new int[][]{{to.x(), from.y() + 1, to.z()}, {to.x(), from.y(), to.z()}};
            case TRAVERSE -> new int[][]{{to.x(), to.y() + 1, to.z()}, {to.x(), to.y(), to.z()}};
            default -> new int[0][];
        };
    }

    /** Sets lookYaw / lookPitch / lookTau to face a point; bigger turns settle more slowly. */
    private void aimAt(LocalPlayer p, Vec3 eye, double x, double y, double z, double minPitch, double maxPitch) {
        double dx = x - eye.x, dy = y - eye.y, dz = z - eye.z;
        lookYaw = AimMath.yawTo(dx, dz);
        lookPitch = Humanizer.clamp(AimMath.pitchTo(dx, dy, dz), minPitch, maxPitch);
        double err = Math.hypot(AimMath.wrap(lookYaw - p.getYRot()), lookPitch - p.getXRot());
        // Fitted to the recording: a 35 degree snap takes about 0.2 s, so the spring settles (~4.7 tau) in that time.
        lookTau = Humanizer.clamp(0.03 + 0.0004 * err, 0.03, 0.08);
    }

    private static double distToSegment(double px, double pz, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az;
        double l2 = dx * dx + dz * dz;
        double t = l2 == 0 ? 0 : Mth.clamp(((px - ax) * dx + (pz - az) * dz) / l2, 0, 1);
        return Math.hypot(px - (ax + t * dx), pz - (az + t * dz));
    }
}