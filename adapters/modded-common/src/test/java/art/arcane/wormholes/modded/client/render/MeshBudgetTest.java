package art.arcane.wormholes.modded.client.render;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class MeshBudgetTest {
    @Test
    public void nothingIsEvictedWithinTheBudget() {
        assertArrayEquals(new int[0], MeshBudget.evictions(new double[] {1.0D, 9.0D}, new long[] {10L, 10L}, 20L, 20L));
    }

    @Test
    public void theFarthestSectionsGoFirstUntilTheRestFits() {
        double[] distances = {4.0D, 100.0D, 1.0D, 64.0D, 25.0D};
        long[] bytes = {10L, 10L, 10L, 10L, 10L};
        assertArrayEquals(new int[] {1, 3}, MeshBudget.evictions(distances, bytes, 50L, 30L));
    }

    @Test
    public void onePassEvictsAsManySectionsAsTheOverflowNeeds() {
        double[] distances = new double[1000];
        long[] bytes = new long[1000];
        for (int index = 0; index < distances.length; index++) {
            distances[index] = index;
            bytes[index] = 1L;
        }
        int[] evicted = MeshBudget.evictions(distances, bytes, 1000L, 900L);
        assertEquals(100, evicted.length);
        assertEquals(999, evicted[0]);
        assertEquals(900, evicted[99]);
    }

    @Test
    public void aFullBudgetReadmitsOnlySectionsNearerThanTheFarthestResidentOne() {
        assertEquals(64.0D, MeshBudget.readmitHorizon(64.0D, 120L, 128L), 0.0D);
    }

    @Test
    public void aBudgetWithRoomReadmitsEverySection() {
        assertEquals(Double.POSITIVE_INFINITY, MeshBudget.readmitHorizon(64.0D, 64L, 128L), 0.0D);
    }

    @Test
    public void theDeviceHeuristicOverItsBudgetTrimsOnlyRetainedMeshes() {
        MeshBudget.Trim trim = MeshBudget.trim(500L, 0L, false, 2000L, 1000L);
        assertNotNull(trim);
        assertFalse(trim.residents());
        assertEquals(2000L, trim.usage());
        assertEquals(875L, trim.target());
    }

    @Test
    public void meshesOverARefusalTrimResidentSectionsToSevenEighthsOfIt() {
        MeshBudget.Trim trim = MeshBudget.trim(800L, 700L, false, 0L, 0L);
        assertNotNull(trim);
        assertTrue(trim.residents());
        assertEquals(800L, trim.usage());
        assertEquals(609L, trim.target());
    }

    @Test
    public void theFrameOfARefusalMakesRoomForTheRefusedSection() {
        MeshBudget.Trim trim = MeshBudget.trim(680L, 700L, true, 0L, 0L);
        assertNotNull(trim);
        assertTrue(trim.residents());
        assertEquals(609L, trim.target());
    }

    @Test
    public void meshesUnderARefusalTrimNothing() {
        assertNull(MeshBudget.trim(650L, 700L, false, 0L, 0L));
    }

    @Test
    public void underARefusalTheDeviceHeuristicStillTrimsOnlyRetainedMeshes() {
        MeshBudget.Trim trim = MeshBudget.trim(650L, 700L, false, 2000L, 1000L);
        assertNotNull(trim);
        assertFalse(trim.residents());
    }

    @Test
    public void nothingReportedTrimsNothing() {
        assertNull(MeshBudget.trim(1L << 40, 0L, false, 0L, 0L));
    }

    @Test
    public void aRefusalIsReleasedWhenSomethingOtherThanTheTrimFreesMeshBytes() {
        assertEquals(0L, MeshBudget.ceiling(500L, 700L, 600L));
    }

    @Test
    public void aRefusalHoldsWhileNothingWasFreedSinceTheTrim() {
        assertEquals(700L, MeshBudget.ceiling(600L, 700L, 600L));
        assertEquals(700L, MeshBudget.ceiling(650L, 700L, 600L));
    }

    @Test
    public void aRefusalHoldsUntilATrimRanUnderIt() {
        assertEquals(700L, MeshBudget.ceiling(100L, 700L, 0L));
    }
}
