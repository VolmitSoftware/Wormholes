package art.arcane.wormholes.network.replication;

import art.arcane.optics.math.CellKeys;

/** The cells one apply call changed; past {@link #MAX_CELLS} it collapses to the whole column. */
public final class SliceChanges {
    public static final int MAX_CELLS = 64;

    private final long[] cells = new long[MAX_CELLS];
    private int count;
    private boolean wholeColumn;

    public void cell(int x, int y, int z) {
        if (wholeColumn) {
            return;
        }
        if (count == MAX_CELLS) {
            wholeColumn = true;
            return;
        }
        cells[count++] = CellKeys.pack(x, y, z);
    }

    public void column() {
        wholeColumn = true;
    }

    public boolean any() {
        return wholeColumn || count > 0;
    }

    public boolean wholeColumn() {
        return wholeColumn;
    }

    public int cellCount() {
        return count;
    }

    public long cell(int index) {
        return cells[index];
    }

    public void reset() {
        count = 0;
        wholeColumn = false;
    }
}
