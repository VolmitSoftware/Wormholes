package art.arcane.wormholes.modded.client.render;

import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PortalFogReachTest {
    private static final int NONE = Integer.MAX_VALUE;

    @Test
    public void viewsWithoutAReachKeepTheRenderDistanceAndFollowItAtOnce() {
        PortalFogReach reach = new PortalFogReach();
        assertEquals(16.0F, reach.distance(16, NONE, 0L), 0.0F);
        assertEquals(8.0F, reach.distance(8, NONE, 1L), 0.0F);
        assertEquals(12.0F, reach.distance(12, 400, 2L), 0.0F);
    }

    @Test
    public void aReachShorterThanTheRenderDistanceEndsTheFogThere() {
        assertEquals(6.0F, new PortalFogReach().distance(16, 96, 0L), 0.0F);
        assertEquals(1.0F, new PortalFogReach().distance(16, 0, 0L), 0.0F);
        assertEquals(16.0F, new PortalFogReach().distance(16, 256, 0L), 0.0F);
    }

    @Test
    public void aShrinkingReachEasesInWithoutOvershooting() {
        PortalFogReach reach = new PortalFogReach();
        assertEquals(16.0F, reach.distance(16, 256, 0L), 0.0F);
        assertEquals(16.0F, reach.distance(16, 128, 0L), 0.0F);
        float previous = 16.0F;
        for (long now = PortalFogReach.SHRINK_NANOS / 10; now < PortalFogReach.SHRINK_NANOS; now += PortalFogReach.SHRINK_NANOS / 10) {
            float distance = reach.distance(16, 128, now);
            assertTrue(distance < previous && distance > 8.0F);
            previous = distance;
        }
        assertEquals(8.0F, reach.distance(16, 128, PortalFogReach.SHRINK_NANOS), 0.0F);
    }

    @Test
    public void aGrowingReachEasesOutSlowerAndAMidwayChangeStartsFromWhereTheFogIs() {
        PortalFogReach reach = new PortalFogReach();
        reach.distance(16, 64, 0L);
        reach.distance(16, NONE, 0L);
        float partway = reach.distance(16, NONE, PortalFogReach.SHRINK_NANOS);
        assertTrue(partway > 4.0F && partway < 10.0F);
        assertEquals(partway, reach.distance(16, 32, PortalFogReach.SHRINK_NANOS), 0.0F);
        assertTrue(reach.distance(16, 32, PortalFogReach.SHRINK_NANOS + 1_000_000L) < partway);
        assertEquals(2.0F, reach.distance(16, 32, 2 * PortalFogReach.SHRINK_NANOS), 0.0F);
        assertEquals(2.0F, reach.distance(16, NONE, 2 * PortalFogReach.SHRINK_NANOS), 0.0F);
        assertTrue(reach.distance(16, NONE, 3 * PortalFogReach.SHRINK_NANOS) < 9.0F);
        assertEquals(16.0F, reach.distance(16, NONE, 2 * PortalFogReach.SHRINK_NANOS + PortalFogReach.GROW_NANOS), 0.0F);
    }

    @Test
    public void fittedDistanceMovesTheFogStartWithTheEnd() {
        CameraRenderState camera = new CameraRenderState();
        FogData full = PortalEnvironment.fog(PortalEnvironmentTest.environment(PortalEnvironmentTest.identity()), camera, 13.0F, 12);
        FogData fitted = PortalEnvironment.fog(PortalEnvironmentTest.environment(PortalEnvironmentTest.identity()), camera, 4.5F, 12);
        assertEquals(208.0F, full.renderDistanceEnd, 0.0F);
        assertEquals(72.0F, fitted.renderDistanceEnd, 0.0F);
        assertEquals(64.8F, fitted.renderDistanceStart, 0.001F);
        assertEquals(72.0F, fitted.skyEnd, 0.0F);
        assertEquals(full.environmentalEnd, fitted.environmentalEnd, 0.0F);
        assertEquals(full.cloudEnd, fitted.cloudEnd, 0.0F);
    }
}
