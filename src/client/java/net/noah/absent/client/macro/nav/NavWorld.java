package net.noah.absent.client.macro.nav;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.noah.absent.client.macro.PathPlanner;

import java.util.HashMap;
import java.util.Map;

/**
 * What the pathfinder needs to know about the world, with each block looked at once per search.
 *
 * Every block is boiled down to flags: PASS (free to walk through), SOLID (has a collision box),
 * HAZARD (lava, magma, fire, cactus...), LIQUID, UNBREAK (bedrock, barriers, treasure chests).
 */
public final class NavWorld {

    public static final byte PASS = 1, SOLID = 2, HAZARD = 4, UNBREAK = 8, LIQUID = 16;

    private final ClientLevel level;
    private final BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
    private final Map<Long, Byte> cache = new HashMap<>();

    public NavWorld(ClientLevel level) { this.level = level; }

    public byte flags(int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        Byte cached = cache.get(key);
        if (cached != null) return cached;

        byte f = 0;
        if (level.isOutsideBuildHeight(y)) {
            f = (byte) (HAZARD | UNBREAK);                      // the void: never go there
        } else {
            m.set(x, y, z);
            BlockState st = level.getBlockState(m);
            boolean hazard = PathPlanner.isHazard(st);
            boolean liquid = !st.getFluidState().isEmpty();
            boolean collides = !st.getCollisionShape(level, m).isEmpty();
            if (hazard) f |= HAZARD;
            if (liquid) f |= LIQUID;
            if (collides) {
                f |= SOLID;
                if (st.getDestroySpeed(level, m) < 0 || st.is(Blocks.CHEST) || Unminable.refused(x, y, z, st)) f |= UNBREAK;
            } else if (!hazard && !liquid) {
                f |= PASS;
            }
        }
        cache.put(key, f);
        return f;
    }

    public boolean passable(int x, int y, int z) { return (flags(x, y, z) & PASS) != 0; }

    /** Both blocks of the player's body are free. */
    public boolean bodyFree(int x, int y, int z) { return passable(x, y, z) && passable(x, y + 1, z); }

    /** A solid, harmless block that can be stood on. */
    public boolean floorOk(int x, int y, int z) {
        byte f = flags(x, y, z);
        return (f & SOLID) != 0 && (f & (HAZARD | LIQUID)) == 0;
    }

    /** The player could stand with their feet in this block. */
    public boolean standable(int x, int y, int z) { return bodyFree(x, y, z) && floorOk(x, y - 1, z); }

    /** Price of getting a block out of the way: 0 if free, INF if it cannot or should not be dug. */
    public double breakCost(int x, int y, int z) {
        byte f = flags(x, y, z);
        if ((f & PASS) != 0) return 0;
        if ((f & (HAZARD | LIQUID | UNBREAK)) != 0) return NavCosts.INF;
        // do not open a wall that has lava or water behind it
        if (bad(x + 1, y, z) || bad(x - 1, y, z) || bad(x, y, z + 1) || bad(x, y, z - 1) || bad(x, y + 1, z))
            return NavCosts.INF;
        return NavCosts.BREAK + NavCosts.BREAK_PENALTY;
    }

    private boolean bad(int x, int y, int z) { return (flags(x, y, z) & (HAZARD | LIQUID)) != 0; }

    /** Cost of clearing both blocks of the body space (feet and head). */
    public double passingCost(int x, int y, int z) { return breakCost(x, y, z) + breakCost(x, y + 1, z); }

    /** Cost of standing here: a good floor, and the body space free or diggable. */
    public double standingCost(int x, int y, int z) {
        if (!floorOk(x, y - 1, z)) return NavCosts.INF;
        return passingCost(x, y, z);
    }

    /**
     * Blocks fallen when stepping into the column at (x, y, z) (0 = there is a floor right here),
     * or -1 when the fall is too long or lands somewhere harmful. At most 3 blocks.
     */
    public int fallDistance(int x, int y, int z) { return fallDistance(x, y, z, 3); }

    /** Same, for a fall of up to {@code maxFall} blocks (more with Jump Boost). */
    public int fallDistance(int x, int y, int z, int maxFall) {
        for (int d = 0; d <= maxFall; d++) {
            int cy = y - d;
            if (!passable(x, cy, z)) return -1;
            if (floorOk(x, cy - 1, z)) return d;
            if ((flags(x, cy - 1, z) & (HAZARD | LIQUID | SOLID)) != 0) return -1;
        }
        return -1;
    }
}