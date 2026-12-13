package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.vertex.QuadInstance;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.CardinalLighting;
import org.junit.Test;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class PortalTerrainLightingTest {
    @Test
    public void separateAoSurvivesActualQuadDirectionalAndTintOperations() {
        int tint = ARGB.color(255, 200, 100, 50);
        short occlusion = (short) ARGB.as8BitChannel(0.5F);
        try (PortalTerrainLighting scope = new PortalTerrainLighting(new PortalTerrainMaterials.Lighting(0.8F, false, true))) {
            QuadInstance quad = new QuadInstance();
            quad.setColor(tint);
            for (int vertex = 0; vertex < 4; vertex++) {
                quad.setBrightness(vertex, PortalTerrainLighting.ambientBrightness(vertex, occlusion));
            }
            quad.scaleBrightness(0.8F);
            for (int vertex = 0; vertex < 4; vertex++) {
                int color = PortalTerrainLighting.vertexColor(quad.getColor(), vertex, quad.getBrightness(vertex));
                assertEquals(127, ARGB.alpha(color));
                assertEquals(160, ARGB.red(color));
                assertEquals(80, ARGB.green(color));
                assertEquals(40, ARGB.blue(color));
            }
        }
        assertEquals(occlusion, PortalTerrainLighting.ambientBrightness(0, occlusion));
        assertEquals(ARGB.scaleRGB(tint, occlusion), PortalTerrainLighting.vertexColor(tint, 0, occlusion));
        assertNull(PortalTerrainLighting.current());
    }

    @Test
    public void rendererBrightnessMovesToAlphaOnlyWhenAoIsSeparate() {
        int tint = ARGB.color(255, 200, 100, 50);
        assertFalse(PortalTerrainLighting.separateAo());
        try (PortalTerrainLighting scope = new PortalTerrainLighting(new PortalTerrainMaterials.Lighting(1.0F, true, false))) {
            assertFalse(PortalTerrainLighting.separateAo());
        }
        try (PortalTerrainLighting scope = new PortalTerrainLighting(new PortalTerrainMaterials.Lighting(1.0F, true, true))) {
            assertTrue(PortalTerrainLighting.separateAo());
            int color = PortalTerrainLighting.ambientAlpha(tint, 0.5F);
            assertEquals(ARGB.as8BitChannel(0.5F), ARGB.alpha(color));
            assertEquals(200, ARGB.red(color));
            assertEquals(100, ARGB.green(color));
            assertEquals(50, ARGB.blue(color));
        }
        assertFalse(PortalTerrainLighting.separateAo());
    }

    @Test
    public void directionalFlagsApplyToBlocksAndFluidFacesAndRestoreAfterFailure() {
        PortalTerrainMaterials.Lighting outer = new PortalTerrainMaterials.Lighting(0.4F, false, false);
        try (PortalTerrainLighting scope = new PortalTerrainLighting(outer)) {
            try {
                try (PortalTerrainLighting nested = new PortalTerrainLighting(new PortalTerrainMaterials.Lighting(0.9F, true, true))) {
                    assertEquals(1, PortalTerrainLighting.directionalBrightness(0.6F), 0);
                    CardinalLighting fluid = PortalTerrainLighting.cardinalLighting(CardinalLighting.DEFAULT);
                    for (Direction direction : Direction.values()) {
                        assertEquals(1, fluid.byFace(direction), 0);
                    }
                    throw new IllegalStateException("Interrupted section compile");
                }
            } catch (IllegalStateException expected) {
                assertSame(outer, PortalTerrainLighting.current());
            }
            assertEquals(0.6F, PortalTerrainLighting.directionalBrightness(0.6F), 0);
            assertSame(CardinalLighting.DEFAULT, PortalTerrainLighting.cardinalLighting(CardinalLighting.DEFAULT));
        }
        assertNull(PortalTerrainLighting.current());
    }

    @Test
    public void simultaneousSectionWorkersKeepIndependentImmutableLighting() throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<PortalTerrainMaterials.Lighting> first = workers.submit(() -> sample(barrier, new PortalTerrainMaterials.Lighting(0.2F, true, false)));
            Future<PortalTerrainMaterials.Lighting> second = workers.submit(() -> sample(barrier, new PortalTerrainMaterials.Lighting(0.8F, false, true)));
            assertEquals(new PortalTerrainMaterials.Lighting(0.2F, true, false), first.get(5, TimeUnit.SECONDS));
            assertEquals(new PortalTerrainMaterials.Lighting(0.8F, false, true), second.get(5, TimeUnit.SECONDS));
            assertNull(PortalTerrainLighting.current());
        } finally {
            workers.shutdownNow();
        }
    }

    private static PortalTerrainMaterials.Lighting sample(CyclicBarrier barrier, PortalTerrainMaterials.Lighting lighting) throws Exception {
        try (PortalTerrainLighting scope = new PortalTerrainLighting(lighting)) {
            barrier.await(3, TimeUnit.SECONDS);
            return PortalTerrainLighting.current();
        } finally {
            assertNull(PortalTerrainLighting.current());
        }
    }
}
