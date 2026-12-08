package net.noah.absent.client.macro.nav;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Blocks the macro learned it cannot dig here. Vanilla says glass, panes and dirt are breakable, but on the server
 * they never break (or take far longer than ore and stone, which break in 0.05-0.15 s in the recording), so
 * "keep attacking" stalls forever. A block that was attacked without breaking is remembered and treated as a wall
 * by the lane planner and the path finder, so the route goes round it. Kept for the whole session.
 */
public final class Unminable {

    private Unminable() {}

    private static final Set<Long> positions = new HashSet<>();
    private static final Set<Block> blocks = new HashSet<>();
    private static final Map<Block, Integer> strikes = new HashMap<>();
    private static final Map<Block, Integer> breaks = new HashMap<>();

    /** An id is refused for good after this many stalls at different spots, if it was never seen to break. */
    private static final int STRIKES_FOR_BLOCK = 2;
    /** A block type seen breaking this often is never refused as a whole (a lag spike must not ban stone). */
    private static final int BREAKS_TO_TRUST = 3;

    public static synchronized void clear() {
        positions.clear(); blocks.clear(); strikes.clear(); breaks.clear();
    }

    /** The block was attacked for too long without breaking. */
    public static synchronized void strike(BlockPos pos, BlockState st) {
        positions.add(pos.asLong());
        Block b = st.getBlock();
        int n = strikes.merge(b, 1, Integer::sum);
        if (n >= STRIKES_FOR_BLOCK && breaks.getOrDefault(b, 0) < BREAKS_TO_TRUST) blocks.add(b);
    }

    /** The block was seen breaking, so its type is fine. */
    public static synchronized void broke(Block b) {
        int n = breaks.merge(b, 1, Integer::sum);
        if (n >= BREAKS_TO_TRUST) { blocks.remove(b); strikes.remove(b); }
    }

    /**
     * Stone and ores are broken instantly (mining spread), so anything that is not is a block to go round: glass and
     * panes (never break on the server), dirt, mithril (wool, prismarine, polished diorite) and crystals (amethyst).
     */
    private static final Map<Block, Boolean> glassCache = new HashMap<>();

    private static boolean neverBreaks(BlockState st) {
        return glassCache.computeIfAbsent(st.getBlock(), b -> {
            String path = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath();
            return path.endsWith("glass") || path.endsWith("glass_pane")
                    || path.contains("dirt") || path.equals("podzol") || path.equals("mud")
                    || path.endsWith("_wool") || path.contains("prismarine") || path.equals("polished_diorite")
                    || path.contains("amethyst");
        });
    }

    public static synchronized boolean refused(int x, int y, int z, BlockState st) {
        return positions.contains(BlockPos.asLong(x, y, z)) || blocks.contains(st.getBlock()) || neverBreaks(st);
    }

    public static boolean refused(BlockPos pos, BlockState st) {
        return refused(pos.getX(), pos.getY(), pos.getZ(), st);
    }

    public static synchronized int count() { return positions.size(); }
}
