package art.arcane.wormholes.network.view;

import art.arcane.optics.math.BlockBox;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewSessionColumnsTest {
    @Test
    void columnsCoverTheBoxOnceAndRunFromTheCentreOutwards() {
        List<long[]> columns = ViewSession.columnsFor(BlockBox.spanning(0, 0, 0, 79, 15, 47));

        assertEquals(15, columns.size());
        assertEquals(2L, columns.getFirst()[0]);
        assertEquals(1L, columns.getFirst()[1]);
        Set<String> seen = new HashSet<String>();
        long previous = 0L;
        for (long[] column : columns) {
            assertTrue(column[0] >= 0L && column[0] <= 4L && column[1] >= 0L && column[1] <= 2L);
            assertTrue(seen.add(column[0] + "," + column[1]));
            long dx = column[0] - 2L;
            long dz = column[1] - 1L;
            long distance = dx * dx + dz * dz;
            assertTrue(distance >= previous, "column " + column[0] + "," + column[1] + " is nearer than the one before it");
            previous = distance;
        }
    }
}
