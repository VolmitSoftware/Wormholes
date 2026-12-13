package art.arcane.wormholes.modded.client.render;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.SectionPos;
import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SectionColumnsTest {
    @Test
    public void addRemoveAndContainsTrackEachSectionOnce() {
        SectionColumns columns = new SectionColumns();
        long key = SectionPos.asLong(3, -4, -7);
        assertTrue(columns.add(key));
        assertFalse(columns.add(key));
        assertTrue(columns.contains(key));
        assertFalse(columns.contains(SectionPos.asLong(3, -3, -7)));
        assertEquals(1, columns.size());
        assertTrue(columns.remove(key));
        assertFalse(columns.remove(key));
        assertTrue(columns.isEmpty());
    }

    @Test
    public void nearestWalkVisitsColumnsByHorizontalDistanceThenSectionsByHeight() {
        SectionColumns columns = new SectionColumns();
        long far = SectionPos.asLong(10, 0, 0);
        long near = SectionPos.asLong(1, 0, 0);
        long sameColumnLow = SectionPos.asLong(0, -3, 0);
        long sameColumnHigh = SectionPos.asLong(0, 1, 0);
        columns.add(far);
        columns.add(near);
        columns.add(sameColumnLow);
        columns.add(sameColumnHigh);
        LongArrayList order = new LongArrayList();
        columns.nearest(0, 0, 0, (long key) -> order.add(key));
        assertEquals(LongArrayList.of(sameColumnHigh, sameColumnLow, near, far), order);
        LongArrayList reverse = new LongArrayList();
        columns.farthest(0, 0, 0, (long key) -> reverse.add(key));
        assertEquals(LongArrayList.of(far, near, sameColumnLow, sameColumnHigh), reverse);
    }

    @Test
    public void walkStopsWhenTheVisitorSaysSoAndMayRemoveTheVisitedKey() {
        SectionColumns columns = new SectionColumns();
        for (int x = -5; x <= 5; x++) {
            columns.add(SectionPos.asLong(x, 2, 0));
        }
        LongArrayList taken = new LongArrayList();
        columns.farthest(0, 2, 0, (long key) -> {
            columns.remove(key);
            taken.add(key);
            return taken.size() < 4;
        });
        assertEquals(4, taken.size());
        assertEquals(7, columns.size());
        for (long key : taken) {
            assertTrue(Math.abs(SectionPos.x(key)) >= 4);
        }
    }

    @Test
    public void walksVisitEveryHeldKeyAcrossSlabsAndNegativeCoordinates() {
        SectionColumns columns = new SectionColumns();
        LongOpenHashSet expected = new LongOpenHashSet();
        Random random = new Random(7L);
        for (int index = 0; index < 2000; index++) {
            long key = SectionPos.asLong(random.nextInt(61) - 30, random.nextInt(200) - 100, random.nextInt(61) - 30);
            columns.add(key);
            expected.add(key);
        }
        assertEquals(expected.size(), columns.size());
        LongOpenHashSet seen = new LongOpenHashSet();
        int[] lastDistance = {-1};
        columns.nearest(40, 0, -40, (long key) -> {
            int dx = SectionPos.x(key) - 40;
            int dz = SectionPos.z(key) + 40;
            int distance = Math.max(Math.abs(dx), Math.abs(dz));
            assertTrue(distance >= lastDistance[0]);
            lastDistance[0] = distance;
            assertTrue(seen.add(key));
            return true;
        });
        assertEquals(expected, seen);
    }

    @Test
    public void aColumnTestSeesEachColumnOnceWithItsHeightRangeAndMarksItsSections() {
        SectionColumns columns = new SectionColumns();
        columns.add(SectionPos.asLong(0, -2, 0));
        columns.add(SectionPos.asLong(0, 70, 0));
        columns.add(SectionPos.asLong(0, 5, 0));
        columns.add(SectionPos.asLong(1, 3, 0));
        columns.add(SectionPos.asLong(-2, 0, 1));
        LongArrayList tested = new LongArrayList();
        LongArrayList passed = new LongArrayList();
        LongArrayList failed = new LongArrayList();
        columns.nearest(0, 0, 0, (int x, int z, int minY, int maxY) -> {
            tested.add(SectionPos.asLong(x, minY, z));
            tested.add(SectionPos.asLong(x, maxY, z));
            return x >= 0;
        }, (long key, boolean columnPassed) -> (columnPassed ? passed : failed).add(key));
        assertEquals(LongArrayList.of(SectionPos.asLong(0, -2, 0), SectionPos.asLong(0, 70, 0), SectionPos.asLong(1, 3, 0),
            SectionPos.asLong(1, 3, 0), SectionPos.asLong(-2, 0, 1), SectionPos.asLong(-2, 0, 1)), tested);
        assertEquals(LongArrayList.of(SectionPos.asLong(0, -2, 0), SectionPos.asLong(0, 5, 0), SectionPos.asLong(0, 70, 0),
            SectionPos.asLong(1, 3, 0)), passed);
        assertEquals(LongArrayList.of(SectionPos.asLong(-2, 0, 1)), failed);
    }

    @Test
    public void aCameraFarFromTheHeldSectionsWalksOnlyTheHeldBounds() {
        SectionColumns columns = new SectionColumns();
        for (int x = 0; x < 9000; x++) {
            columns.add(SectionPos.asLong(1_000_000 + x, 0, -500_000));
        }
        long[] first = {0L};
        columns.nearest(0, 0, 0, (long key) -> {
            first[0] = key;
            return false;
        });
        assertEquals(SectionPos.asLong(1_000_000, 0, -500_000), first[0]);
        long[] last = {0L};
        columns.farthest(0, 0, 0, (long key) -> {
            last[0] = key;
            return false;
        });
        assertEquals(SectionPos.asLong(1_008_999, 0, -500_000), last[0]);
    }
}
