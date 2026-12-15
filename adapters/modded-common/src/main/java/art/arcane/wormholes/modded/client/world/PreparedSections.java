package art.arcane.wormholes.modded.client.world;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/** Work for one immutable plugin arrival snapshot. A new view area needs its own meshes. */
final class PreparedSections {
    private final LongArrayList nodes = new LongArrayList();
    private BlockPos[] origins;
    private ViewArea area;
    private int next;

    void add(long section) {
        nodes.add(section);
    }

    void order(SectionPos landing) {
        nodes.sort((long left, long right) -> Long.compare(distance(left, landing), distance(right, landing)));
        origins = new BlockPos[nodes.size()];
        for (int i = 0; i < origins.length; i++) {
            origins[i] = SectionPos.of(nodes.getLong(i)).origin();
        }
    }

    private static long distance(long section, SectionPos landing) {
        long x = SectionPos.x(section) - landing.x();
        long y = SectionPos.y(section) - landing.y();
        long z = SectionPos.z(section) - landing.z();
        return x * x + y * y + z * z;
    }

    LongList nodes() {
        return nodes;
    }

    BlockPos origin(int index) {
        return origins[index];
    }

    boolean bound(ViewArea current) {
        return current != null && area == current;
    }

    boolean submitted(ViewArea current) {
        return bound(current) && next == nodes.size();
    }

    /** Keep one more batch ready for the builders. Do not add work behind a full queue. */
    void submit(ViewArea current, int free, int queued, Build build) {
        if (current != area) {
            area = current;
            next = 0;
        }
        if (free <= 0) {
            return;
        }
        int available = Math.max(9, free * 2) - queued;
        // Once the queue drains, check for cancelled builds without interrupting active workers.
        int start = next == nodes.size() && queued == 0 ? 0 : next;
        for (int index = start; index < nodes.size() && available > 0; index++) {
            if (build.schedule(nodes.getLong(index), origins[index], index < next)) {
                available--;
            }
            next = Math.max(next, index + 1);
        }
    }

    @FunctionalInterface
    interface Build {
        boolean schedule(long section, BlockPos origin, boolean submitted);
    }
}
