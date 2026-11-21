package art.arcane.wormholes.modded.client.render;

import java.util.Map;
import java.util.TreeMap;

/** First-fit ranges of a vertex buffer's capacity, with freed neighbours merged back into one range. */
final class PortalVertexRanges {
    /** Free ranges, start to length, never adjacent. */
    private final TreeMap<Integer, Integer> free = new TreeMap<>();
    private int capacity;

    PortalVertexRanges(int capacity) {
        this.capacity = capacity;
        free.put(0, capacity);
    }

    int capacity() {
        return capacity;
    }

    /** The start of a free range of {@code count} vertices, now taken, or -1 when none fits. */
    int allocate(int count) {
        for (Map.Entry<Integer, Integer> range : free.entrySet()) {
            int length = range.getValue();
            if (length >= count) {
                int start = range.getKey();
                free.remove(start);
                if (length > count) {
                    free.put(start + count, length - count);
                }
                return start;
            }
        }
        return -1;
    }

    void release(int start, int count) {
        int end = start + count;
        Map.Entry<Integer, Integer> before = free.floorEntry(start);
        if (before != null && before.getKey() + before.getValue() == start) {
            start = before.getKey();
            free.remove(start);
        }
        Integer after = free.remove(end);
        if (after != null) {
            end += after;
        }
        free.put(start, end - start);
    }

    /**
     * The capacity to grow to so {@code count} more vertices fit at the end: at least double, counting a free range
     * that already reaches the end.
     */
    int grownCapacity(int count) {
        Map.Entry<Integer, Integer> last = free.lastEntry();
        int tail = last != null && last.getKey() + last.getValue() == capacity ? last.getValue() : 0;
        return Math.max(capacity * 2, capacity - tail + count);
    }

    /** Extends the capacity to {@code grown}, merging the new space with a free range at the old end. */
    void grow(int grown) {
        int previous = capacity;
        capacity = grown;
        release(previous, grown - previous);
    }
}
