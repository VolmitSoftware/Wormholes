package art.arcane.wormholes.modded.client.render.metal;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class SectionSlotRangesTest {
    private final Object main = new Object();
    private final Object nether = new Object();
    private final Object end = new Object();

    @Test
    public void theFirstWorldKeepsTheVanillaIndicesAndTheNextIsPackedAfterIt() {
        SectionSlotRanges<Object> ranges = new SectionSlotRanges<Object>();
        assertEquals(0, ranges.allocate(main, 36504));
        assertEquals(36504, ranges.allocate(nether, 36504));
        assertSame(main, ranges.owner(0));
        assertSame(main, ranges.owner(36503));
        assertSame(nether, ranges.owner(36504));
        assertSame(nether, ranges.owner(73007));
        assertNull(ranges.owner(73008));
        assertNull(ranges.owner(-1));
    }

    @Test
    public void aFreedRangeIsReusedByTheFirstWorldThatFitsAndNeverOverlapsALiveOne() {
        SectionSlotRanges<Object> ranges = new SectionSlotRanges<Object>();
        ranges.allocate(main, 100);
        ranges.allocate(nether, 100);
        ranges.release(main);
        assertNull(ranges.owner(50));
        assertEquals(200, ranges.allocate(end, 150));
        assertEquals(0, ranges.allocate(main, 100));
        assertSame(main, ranges.owner(99));
        assertSame(nether, ranges.owner(100));
        assertSame(end, ranges.owner(349));
    }

    @Test
    public void aRendererThatChangesRenderDistanceGetsItsOwnRangeBackWhenItStillFits() {
        SectionSlotRanges<Object> ranges = new SectionSlotRanges<Object>();
        ranges.allocate(main, 2904);
        ranges.allocate(nether, 2904);
        ranges.release(main);
        assertEquals(0, ranges.allocate(main, 1176));
        ranges.release(main);
        assertEquals(5808, ranges.allocate(main, 6936));
    }

    @Test
    public void aWorldHoldsOneRangeAtATime() {
        SectionSlotRanges<Object> ranges = new SectionSlotRanges<Object>();
        ranges.allocate(main, 10);
        assertThrows(IllegalStateException.class, () -> ranges.allocate(main, 10));
        assertThrows(IllegalArgumentException.class, () -> ranges.allocate(nether, 0));
    }

    @Test
    public void releasingAWorldWithoutARangeChangesNothing() {
        SectionSlotRanges<Object> ranges = new SectionSlotRanges<Object>();
        ranges.allocate(main, 10);
        ranges.release(nether);
        assertSame(main, ranges.owner(9));
        assertEquals(List.of(main), ranges.owners());
    }

    @Test
    public void onlyTheWorldBeingTornDownMayWipeTheSharedStore() {
        SectionSlotRanges<Object> ranges = new SectionSlotRanges<Object>();
        assertTrue(ranges.onlyHeldBy(null));
        ranges.allocate(main, 10);
        assertTrue(ranges.onlyHeldBy(main));
        assertFalse(ranges.onlyHeldBy(null));
        ranges.allocate(nether, 10);
        assertFalse(ranges.onlyHeldBy(main));
        ranges.release(nether);
        assertTrue(ranges.onlyHeldBy(main));
        assertFalse(ranges.onlyHeldBy(nether));
    }

    @Test
    public void everySlotOfEveryLiveRangeMapsBackToItsOwner() {
        SectionSlotRanges<Object> ranges = new SectionSlotRanges<Object>();
        int[] sizes = {7, 1, 13, 4, 9};
        Object[] owners = new Object[sizes.length];
        for (int index = 0; index < sizes.length; index++) {
            owners[index] = new Object();
            ranges.allocate(owners[index], sizes[index]);
        }
        ranges.release(owners[1]);
        ranges.release(owners[3]);
        Object reused = new Object();
        assertEquals(7, ranges.allocate(reused, 1));
        int covered = 0;
        for (int slot = 0; slot < 64; slot++) {
            Object owner = ranges.owner(slot);
            if (owner != null) {
                covered++;
                int base = ranges.base(owner);
                assertTrue(slot >= base && slot < base + ranges.size(owner));
            }
        }
        assertEquals(7 + 1 + 13 + 9, covered);
    }
}
