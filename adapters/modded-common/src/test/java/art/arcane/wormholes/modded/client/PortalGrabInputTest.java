package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;
import art.arcane.optics.transform.Affine;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import org.junit.Test;

import static org.junit.Assert.*;

public class PortalGrabInputTest extends MinecraftTestBase {
    @Test
    public void modifierChangesAndReversalsDoNotInheritTrackpadRemainders() {
        assertEquals(Action.DISTANCE, PortalGrabInput.adjustment(false, false, false));
        assertEquals(Action.SIZE, PortalGrabInput.adjustment(false, true, false));
        assertEquals(Action.YAW, PortalGrabInput.adjustment(true, false, false));
        assertEquals(Action.PITCH, PortalGrabInput.adjustment(true, true, false));
        assertEquals(Action.ROLL, PortalGrabInput.adjustment(true, false, true));
        PortalGrabInput input = new PortalGrabInput();
        assertEquals(0, input.steps(Action.YAW, .75));
        assertEquals(0, input.steps(Action.SIZE, .5));
        assertEquals(1, input.steps(Action.SIZE, .75));
        assertEquals(-1, input.steps(Action.SIZE, -1));
        assertEquals(8, input.steps(Action.YAW, 30));
        assertEquals(0, input.steps(Action.YAW, .1));
    }

    @Test
    public void interpolationIsFrameStableAndNewerInputWins() {
        PortalSamples samples = new PortalSamples();
        PortalAffine first = pose(1, 10);
        PortalAffine next = pose(2, 20);
        samples.accept(first, 0);
        samples.accept(next, 50_000_000);
        samples.accept(first, 56_000_000);
        var middle = samples.render(75_000_000);
        assertSame(middle, samples.render(75_000_000));
        assertEquals(15, middle.apertureToSource().point(Vec3d.ZERO).x(), 1e-6);
        assertSame(next, samples.latest());
        assertSame(next, samples.render(100_000_000));
        assertSame(next, samples.render(120_000_000));
    }

    @Test
    public void interruptedBlendStartsAtTheCurrentRenderedPose() {
        var samples = new PortalSamples();
        samples.accept(pose(1, 0), 0);
        samples.accept(pose(2, 10), 1_000_000);
        var middle = samples.render(26_000_000);
        var end = pose(3, 15);
        samples.accept(end, 26_000_000);
        assertSame(middle, samples.render(26_000_000));
        assertEquals(10, samples.render(51_000_000).apertureToSource().translation().x(), 1e-9);
        assertSame(end, samples.render(76_000_000));
    }

    @Test
    public void revertingToOriginalGeometryClearsThePreview() throws Exception {
        ClientViewHarness h = new ClientViewHarness(ViewStreamCapability.ALL);
        int key = ClientViewHarness.PORTAL_KEY;
        h.receive(new ViewStreamMessage.Portal(key, 1, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE), 0);
        h.receive(pose(1, 16), ViewStreamLimits.FLAG_LAST);
        h.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, ClientViewHarness.EYE_Z);
        assertNotNull(h.session.affine(key));
        h.receive(new ViewStreamMessage.Portal(key, 2, ClientViewHarness.geometry(), ApertureCoating.NONE, ViewStyle.NONE),
            ViewStreamLimits.FLAG_LAST);
        h.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, ClientViewHarness.EYE_Z);
        assertNull(h.session.affine(key));
    }

    private static PortalAffine pose(long tick, int x) {
        return new PortalAffine(ClientViewHarness.PORTAL_KEY, tick, Affine.translation(x, 0, 0),
            Affine.translation(100 - x, 0, 0), ShapeDescriptor.FULL);
    }
}
