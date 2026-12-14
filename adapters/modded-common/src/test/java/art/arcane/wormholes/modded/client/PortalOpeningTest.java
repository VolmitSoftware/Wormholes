package art.arcane.wormholes.modded.client;

import art.arcane.optics.shape.FitMode;
import art.arcane.optics.shape.PlaneShape;
import art.arcane.optics.shape.PlaneTransform;
import art.arcane.optics.shape.Shapes;
import art.arcane.wormholes.modded.client.WormholesClientConfig.OpenAnimation;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class PortalOpeningTest {
    @Test
    public void revealsStartAtTheCentreAndFinishOnTheUnmodifiedMesh() {
        PlaneShape plane = PlaneShape.full(1, 1);
        for (OpenAnimation mode : OpenAnimation.values()) {
            PortalOpening opening = new PortalOpening(mode, 10L);
            var start = opening.frame(10L);
            if (mode == OpenAnimation.OFF || mode == OpenAnimation.PARTICLES) {
                assertSame(PortalOpening.Frame.OPEN, start);
                continue;
            }
            assertTrue(mode.key(), start.active());
            assertFalse(mode.key(), start.mesh(plane, 1, null).isEmpty());
            assertFalse(mode.key(), start.clipped(plane).contains(.95, .95));
            var end = opening.frame(10L + PortalOpening.DURATION_NANOS);
            assertSame(PortalOpening.Frame.OPEN, end);
            assertEquals(plane.mesh(8, null).triangleCount(), end.mesh(plane, 8, null).triangleCount());
        }
    }

    @Test
    public void tearRunsVerticallyBeforeWideningAndNeverFillsAMaskedCell() {
        var tear = new PortalOpening(OpenAnimation.TEAR, 0).frame(180_000_000L);
        PlaneShape plane = PlaneShape.full(2, 3);
        assertTrue(tear.clipped(plane).contains(1, .15));
        assertFalse(tear.clipped(plane).contains(1.8, 1.5));
        var left = tear.mesh(plane, 8, new long[] {0b010101});
        assertFalse(left.isEmpty());
        for (int i = 0; i < left.vertexCount(); i++) {
            assertTrue(left.positions()[2 * i] <= 1);
        }
    }

    @Test
    public void revealPreservesRotatedLetterboxedHoles() {
        PlaneShape ring = PlaneShape.fit(Shapes.ring(.95, .4), FitMode.CONTAIN, 8, 3, PlaneTransform.rotation(90));
        PlaneShape clipped = new PortalOpening(OpenAnimation.IRIS, 0).frame(440_000_000L).clipped(ring);
        assertFalse(clipped.contains(4, 1.5));
        assertFalse(clipped.contains(.5, 1.5));
        assertTrue(clipped.contains(5, 1.5));
    }
}
