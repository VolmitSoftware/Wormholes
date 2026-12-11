package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.table.ProjectionTable;

import java.util.Arrays;

/**
 * The streamed projections one frame draws, in plan order, and the table row each one reads. Rows are sorted by
 * recursion depth and keep plan order within a depth, so every parent row precedes its children.
 */
final class StreamedProjectionPlan {
    private int[] parents = new int[16];
    private int[] depths = new int[16];
    private int[] rows = new int[16];
    private int[] indices = new int[16];
    private int size;
    private boolean assigned;

    /** Adds a projection under {@code parent} (a plan index, or NO_PARENT for a root) and returns its plan index. */
    int add(int parent, int depth) {
        if (parent == ProjectionTable.NO_PARENT ? depth != 0 : parent < 0 || parent >= size || depth != depths[parent] + 1) {
            throw new IllegalArgumentException("Projection at depth " + depth + " cannot sit under plan index " + parent);
        }
        if (size == parents.length) {
            int capacity = Math.multiplyExact(size, 2);
            parents = Arrays.copyOf(parents, capacity);
            depths = Arrays.copyOf(depths, capacity);
            rows = Arrays.copyOf(rows, capacity);
            indices = Arrays.copyOf(indices, capacity);
        }
        parents[size] = parent;
        depths[size] = depth;
        assigned = false;
        return size++;
    }

    void assignRows() {
        int maxDepth = 0;
        for (int index = 0; index < size; index++) {
            maxDepth = Math.max(maxDepth, depths[index]);
        }
        int[] starts = new int[maxDepth + 2];
        for (int index = 0; index < size; index++) {
            starts[depths[index] + 1]++;
        }
        for (int depth = 1; depth < starts.length; depth++) {
            starts[depth] += starts[depth - 1];
        }
        for (int index = 0; index < size; index++) {
            int row = starts[depths[index]]++;
            rows[index] = row;
            indices[row] = index;
        }
        assigned = true;
    }

    int size() {
        return size;
    }

    int depth(int index) {
        return depths[checked(index)];
    }

    int row(int index) {
        requireAssigned();
        return rows[checked(index)];
    }

    /** The plan index drawn from {@code row}. */
    int index(int row) {
        requireAssigned();
        return indices[checked(row)];
    }

    int parentRow(int index) {
        int parent = parents[checked(index)];
        return parent == ProjectionTable.NO_PARENT ? ProjectionTable.NO_PARENT : row(parent);
    }

    void clear() {
        size = 0;
        assigned = false;
    }

    private int checked(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("Plan index " + index + " outside " + size + " projections");
        }
        return index;
    }

    private void requireAssigned() {
        if (!assigned) {
            throw new IllegalStateException("Rows are not assigned for this plan");
        }
    }
}
