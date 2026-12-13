package art.arcane.wormholes.modded.client.render;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongPredicate;
import net.minecraft.core.SectionPos;

/**
 * A set of section keys held by column in 64-section slabs, walked nearest or farthest first from a camera section:
 * square rings of columns around it, then sections in a column by vertical distance. A walk costs the columns of the
 * held bounds it passes and the keys it visits, and it stops as soon as the visitor says so.
 */
final class SectionColumns {
    /** Looks at a column before its sections are visited; {@code minY} and {@code maxY} bound the held section heights. */
    @FunctionalInterface
    interface ColumnTest {
        boolean test(int x, int z, int minY, int maxY);
    }

    /** Visits one key with whether its column passed the walk's {@link ColumnTest}; returns false to stop the walk. */
    @FunctionalInterface
    interface SectionVisitor {
        boolean visit(long key, boolean columnPassed);
    }

    private static final int SLAB_BITS = 6;
    private final Long2LongOpenHashMap slabs = new Long2LongOpenHashMap();
    private final int[] columnYs = new int[256];
    private int size;
    private int minX = Integer.MAX_VALUE;
    private int maxX = Integer.MIN_VALUE;
    private int minZ = Integer.MAX_VALUE;
    private int maxZ = Integer.MIN_VALUE;
    private int minSlab = Integer.MAX_VALUE;
    private int maxSlab = Integer.MIN_VALUE;

    boolean add(long key) {
        int y = SectionPos.y(key);
        long slab = slab(SectionPos.x(key), y >> SLAB_BITS, SectionPos.z(key));
        long bits = slabs.get(slab);
        long bit = 1L << (y & 63);
        if ((bits & bit) != 0L) {
            return false;
        }
        if (size == 0) {
            clear();
        }
        slabs.put(slab, bits | bit);
        size++;
        minX = Math.min(minX, SectionPos.x(key));
        maxX = Math.max(maxX, SectionPos.x(key));
        minZ = Math.min(minZ, SectionPos.z(key));
        maxZ = Math.max(maxZ, SectionPos.z(key));
        minSlab = Math.min(minSlab, y >> SLAB_BITS);
        maxSlab = Math.max(maxSlab, y >> SLAB_BITS);
        return true;
    }

    boolean remove(long key) {
        int y = SectionPos.y(key);
        long slab = slab(SectionPos.x(key), y >> SLAB_BITS, SectionPos.z(key));
        long bits = slabs.get(slab);
        long bit = 1L << (y & 63);
        if ((bits & bit) == 0L) {
            return false;
        }
        if (bits == bit) {
            slabs.remove(slab);
        } else {
            slabs.put(slab, bits & ~bit);
        }
        size--;
        return true;
    }

    boolean contains(long key) {
        int y = SectionPos.y(key);
        return (slabs.get(slab(SectionPos.x(key), y >> SLAB_BITS, SectionPos.z(key))) & 1L << (y & 63)) != 0L;
    }

    int size() {
        return size;
    }

    boolean isEmpty() {
        return size == 0;
    }

    void clear() {
        slabs.clear();
        size = 0;
        minX = Integer.MAX_VALUE;
        maxX = Integer.MIN_VALUE;
        minZ = Integer.MAX_VALUE;
        maxZ = Integer.MIN_VALUE;
        minSlab = Integer.MAX_VALUE;
        maxSlab = Integer.MIN_VALUE;
    }

    /** Visits keys nearest first from section {@code (x, y, z)} while {@code visitor} returns true; it may remove the key it is given. */
    void nearest(int x, int y, int z, LongPredicate visitor) {
        walk(x, y, z, null, (long key, boolean columnPassed) -> visitor.test(key), true);
    }

    /**
     * Visits keys nearest first like {@link #nearest(int, int, int, LongPredicate)}, testing each column once before its
     * sections so the visitor can skip per-section work for a column that failed.
     */
    void nearest(int x, int y, int z, ColumnTest columns, SectionVisitor visitor) {
        walk(x, y, z, columns, visitor, true);
    }

    /** Visits keys farthest first from section {@code (x, y, z)} while {@code visitor} returns true; it may remove the key it is given. */
    void farthest(int x, int y, int z, LongPredicate visitor) {
        walk(x, y, z, null, (long key, boolean columnPassed) -> visitor.test(key), false);
    }

    private void walk(int x, int y, int z, ColumnTest columns, SectionVisitor visitor, boolean nearest) {
        if (size == 0) {
            return;
        }
        int inner = Math.max(0, Math.max(Math.max(minX - x, x - maxX), Math.max(minZ - z, z - maxZ)));
        int outer = Math.max(Math.max(Math.abs(minX - x), Math.abs(maxX - x)), Math.max(Math.abs(minZ - z), Math.abs(maxZ - z)));
        for (int step = 0; step <= outer - inner && size > 0; step++) {
            if (!ring(x, y, z, nearest ? inner + step : outer - step, columns, visitor, nearest)) {
                return;
            }
        }
    }

    /** Visits the columns at Chebyshev distance {@code radius} inside the held bounds; false once the visitor stops. */
    private boolean ring(int x, int y, int z, int radius, ColumnTest columns, SectionVisitor visitor, boolean nearest) {
        if (radius == 0) {
            return column(x, z, y, columns, visitor, nearest);
        }
        int fromX = Math.max(-radius, minX - x);
        int toX = Math.min(radius, maxX - x);
        for (int side = -radius; side <= radius; side += 2 * radius) {
            if (z + side >= minZ && z + side <= maxZ) {
                for (int dx = fromX; dx <= toX; dx++) {
                    if (!column(x + dx, z + side, y, columns, visitor, nearest)) {
                        return false;
                    }
                }
            }
        }
        int fromZ = Math.max(-radius + 1, minZ - z);
        int toZ = Math.min(radius - 1, maxZ - z);
        for (int side = -radius; side <= radius; side += 2 * radius) {
            if (x + side >= minX && x + side <= maxX) {
                for (int dz = fromZ; dz <= toZ; dz++) {
                    if (!column(x + side, z + dz, y, columns, visitor, nearest)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private boolean column(int x, int z, int y, ColumnTest columns, SectionVisitor visitor, boolean nearest) {
        int held = columnSections(x, z);
        if (held == 0) {
            return true;
        }
        boolean passed = columns == null || columns.test(x, z, columnYs[0], columnYs[held - 1]);
        order(held, y, nearest);
        for (int section = 0; section < held; section++) {
            if (!visitor.visit(SectionPos.asLong(x, columnYs[section], z), passed)) {
                return false;
            }
        }
        return true;
    }

    /** Fills {@link #columnYs} with the column's section heights from lowest to highest; returns how many. */
    private int columnSections(int x, int z) {
        int held = 0;
        for (int slabY = minSlab; slabY <= maxSlab && held < columnYs.length; slabY++) {
            long bits = slabs.get(slab(x, slabY, z));
            while (bits != 0L && held < columnYs.length) {
                int bit = Long.numberOfTrailingZeros(bits);
                columnYs[held++] = (slabY << SLAB_BITS) + bit;
                bits &= bits - 1L;
            }
        }
        return held;
    }

    /** Orders the first {@code held} heights of {@link #columnYs} by distance from {@code y}. */
    private void order(int held, int y, boolean nearest) {
        for (int index = 1; index < held; index++) {
            int value = columnYs[index];
            int distance = Math.abs(value - y);
            int position = index;
            while (position > 0 && (nearest ? Math.abs(columnYs[position - 1] - y) > distance : Math.abs(columnYs[position - 1] - y) < distance)) {
                columnYs[position] = columnYs[position - 1];
                position--;
            }
            columnYs[position] = value;
        }
    }

    private static long slab(int x, int slabY, int z) {
        return SectionPos.asLong(x, slabY, z);
    }
}
