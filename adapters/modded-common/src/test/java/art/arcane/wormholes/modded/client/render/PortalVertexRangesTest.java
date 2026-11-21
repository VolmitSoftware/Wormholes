package art.arcane.wormholes.modded.client.render;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PortalVertexRangesTest {
    @Test
    public void allocatesFirstFitFromTheStart() {
        PortalVertexRanges ranges = new PortalVertexRanges(100);
        assertEquals(0, ranges.allocate(40));
        assertEquals(40, ranges.allocate(40));
        assertEquals(-1, ranges.allocate(40));
        assertEquals(80, ranges.allocate(20));
    }

    @Test
    public void freedNeighboursMergeIntoOneRange() {
        PortalVertexRanges ranges = new PortalVertexRanges(90);
        int first = ranges.allocate(30);
        int second = ranges.allocate(30);
        int third = ranges.allocate(30);
        ranges.release(first, 30);
        ranges.release(third, 30);
        assertEquals(-1, ranges.allocate(60));
        ranges.release(second, 30);
        assertEquals(0, ranges.allocate(90));
    }

    @Test
    public void growthJoinsAFreeTailAndAtLeastDoubles() {
        PortalVertexRanges ranges = new PortalVertexRanges(100);
        ranges.allocate(70);
        assertEquals(-1, ranges.allocate(50));
        assertEquals(200, ranges.grownCapacity(50));
        ranges.grow(200);
        assertEquals(70, ranges.allocate(130));
        assertEquals(-1, ranges.allocate(1));
    }

    @Test
    public void growthMakesRoomForARangeLargerThanDouble() {
        PortalVertexRanges ranges = new PortalVertexRanges(100);
        ranges.allocate(100);
        assertEquals(600, ranges.grownCapacity(500));
        ranges.grow(600);
        assertEquals(100, ranges.allocate(500));
    }
}
