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
    public void everyRevealStepPreservesTheHoleAndExcludedFrameCells() {
        PlaneShape plane = PlaneShape.fit(Shapes.ring(1, .45), FitMode.STRETCH, 4, 4);
        // Mask the two rightmost cells across the middle of the ring.
        long[] mask = {0xF77F};
        for (OpenAnimation mode : new OpenAnimation[] {OpenAnimation.TEAR, OpenAnimation.SINGULARITY,
                OpenAnimation.IRIS, OpenAnimation.ROTATE}) {
            PortalOpening opening = new PortalOpening(mode, 0);
            assertTrue(mode.key(), opening.frame(0).mesh(plane, 8, mask).isEmpty());
            for (int step = 0; step < 36; step++) {
                long midpoint = (2L * step + 1) * PortalOpening.DURATION_NANOS / 72;
                var frame = opening.frame(midpoint);
                assertEquals(step + 1, frame.step());
                assertEquals(frame, opening.frame(midpoint + 1));
                var mesh = frame.mesh(plane, 8, mask);
                float[] positions = mesh.positions();
                for (int i = 0; i < positions.length; i += 2) {
                    float x = positions[i], y = positions[i + 1];
                    assertTrue(x >= 0 && x <= 4 && y >= 0 && y <= 4);
                    assertTrue("hole", Math.hypot(x - 2, y - 2) >= .8999);
                    assertTrue("masked cells", x <= 3 || y <= 1 || y >= 3);
                }
                if (step == 35) {
                    assertFalse(mode.key(), mesh.isEmpty());
                }
            }
            assertSame(PortalOpening.Frame.OPEN, opening.frame(PortalOpening.DURATION_NANOS));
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
