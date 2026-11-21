package art.arcane.wormholes.modded.client.render;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.SectionPos;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PortalOcclusionWalkTest {
    private static final int DOWN = 0;
    private static final int UP = 1;
    private static final int NORTH = 2;
    private static final int SOUTH = 3;
    private static final int WEST = 4;
    private static final int EAST = 5;

    private static long key(int x, int y, int z) {
        return SectionPos.asLong(x, y, z);
    }

    private static long pair(int from, int to) {
        return 1L << (from * 6 + to) | 1L << (to * 6 + from);
    }

    private static PortalOcclusionWalk.Bounds box(int size) {
        return new PortalOcclusionWalk.Bounds(0, 0, 0, size - 1, 0, size - 1);
    }

    @Test
    public void openSpaceIsFullyVisible() {
        PortalOcclusionWalk.Result visible = PortalOcclusionWalk.visible(LongArrayList.of(key(0, 0, 0)), 0, 0, -1, box(4),
            section -> PortalOcclusionWalk.OPEN, section -> true);
        assertEquals(16, visible.count());
    }

    @Test
    public void solidSectionsHideWhatLiesBehindThem() {
        Long2LongOpenHashMap visibility = new Long2LongOpenHashMap();
        visibility.defaultReturnValue(PortalOcclusionWalk.OPEN);
        for (int x = 0; x < 4; x++) {
            visibility.put(key(x, 0, 1), 0L);
        }
        PortalOcclusionWalk.Result visible = PortalOcclusionWalk.visible(LongArrayList.of(key(1, 0, 0)), 1, 0, -1, box(4),
            visibility::get, section -> true);
        assertTrue(visible.contains(key(3, 0, 0)));
        assertTrue(visible.contains(key(2, 0, 1)));
        assertFalse(visible.contains(key(2, 0, 2)));
        assertFalse(visible.contains(key(0, 0, 3)));
    }

    @Test
    public void aTunnelOnlyLetsTheWalkThroughItsOpenFaces() {
        Long2LongOpenHashMap visibility = new Long2LongOpenHashMap();
        visibility.defaultReturnValue(PortalOcclusionWalk.OPEN);
        for (int x = 0; x < 3; x++) {
            visibility.put(key(x, 0, 1), x == 1 ? pair(NORTH, SOUTH) : 0L);
        }
        PortalOcclusionWalk.Result visible = PortalOcclusionWalk.visible(LongArrayList.of(key(1, 0, 0)), 1, 0, -1, box(3),
            visibility::get, section -> true);
        assertTrue(visible.contains(key(1, 0, 2)));
        assertTrue(visible.contains(key(0, 0, 2)));
        assertTrue(visible.contains(key(1, 0, 1)));
    }

    @Test
    public void theWalkNeverTurnsBackTowardTheCamera() {
        Long2LongOpenHashMap visibility = new Long2LongOpenHashMap();
        visibility.defaultReturnValue(PortalOcclusionWalk.OPEN);
        visibility.put(key(1, 0, 1), 0L);
        PortalOcclusionWalk.Result visible = PortalOcclusionWalk.visible(LongArrayList.of(key(1, 0, 0)), 1, 0, -5, new PortalOcclusionWalk.Bounds(0, 0, 0, 2, 0, 2),
            visibility::get, section -> true);
        assertFalse(visible.contains(key(1, 0, 2)));
        assertTrue(visible.contains(key(0, 0, 2)));
    }

    @Test
    public void sectionsTheFilterRejectsAreNeitherShownNorCrossed() {
        PortalOcclusionWalk.Result visible = PortalOcclusionWalk.visible(LongArrayList.of(key(0, 0, 0)), 0, 0, -1, box(3),
            section -> PortalOcclusionWalk.OPEN, section -> SectionPos.z(section) != 1);
        assertFalse(visible.contains(key(0, 0, 1)));
        assertFalse(visible.contains(key(0, 0, 2)));
        assertTrue(visible.contains(key(2, 0, 0)));
    }

    @Test
    public void seedsOutsideTheBoundsAreIgnored() {
        PortalOcclusionWalk.Result visible = PortalOcclusionWalk.visible(LongArrayList.of(key(9, 0, 9)), 0, 0, 0, box(2),
            section -> PortalOcclusionWalk.OPEN, section -> true);
        assertEquals(0, visible.count());
    }

    @Test
    public void sectionsOutsideTheBoundsCountAsVisible() {
        PortalOcclusionWalk.Result visible = PortalOcclusionWalk.visible(LongArrayList.of(key(0, 0, 0)), 0, 0, -1, box(2),
            section -> 0L, section -> true);
        assertTrue(visible.contains(key(0, 0, 0)));
        assertFalse(visible.contains(key(1, 0, 1)));
        assertTrue(visible.contains(key(5, 0, 5)));
        assertTrue(visible.contains(key(0, 3, 0)));
    }

    @Test
    public void verticalPassagesConnectUpAndDown() {
        Long2LongOpenHashMap visibility = new Long2LongOpenHashMap();
        visibility.defaultReturnValue(0L);
        visibility.put(key(0, 0, 0), pair(UP, DOWN) | pair(EAST, UP));
        visibility.put(key(0, 1, 0), pair(DOWN, WEST) | pair(DOWN, UP));
        PortalOcclusionWalk.Result visible = PortalOcclusionWalk.visible(LongArrayList.of(key(0, 0, 0)), 0, -1, 0,
            new PortalOcclusionWalk.Bounds(0, 0, 0, 0, 2, 0), visibility::get, section -> true);
        assertTrue(visible.contains(key(0, 1, 0)));
        assertTrue(visible.contains(key(0, 2, 0)));
    }
}
