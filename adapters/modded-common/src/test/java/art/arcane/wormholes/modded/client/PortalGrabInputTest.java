package art.arcane.wormholes.modded.client;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;
import art.arcane.optics.transform.Affine;
import art.arcane.optics.transform.Quaternion;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import org.junit.Test;

import java.util.ArrayList;

import static org.junit.Assert.*;

public class PortalGrabInputTest extends MinecraftTestBase {
    @Test
    public void modifierChangesAndReversalsDoNotInheritTrackpadRemainders() {
        assertEquals(Action.DISTANCE, PortalGrabInput.adjustment(false, false, false, true));
        assertEquals(Action.ROLL, PortalGrabInput.adjustment(false, true, false, true));
        assertEquals(Action.SIZE, PortalGrabInput.adjustment(false, false, true, true));
        assertEquals(Action.YAW, PortalGrabInput.adjustment(true, false, false, true));
        assertEquals(Action.PITCH, PortalGrabInput.adjustment(true, true, false, true));
        assertEquals(Action.ROLL, PortalGrabInput.adjustment(true, false, true, true));
        assertEquals(Action.SIZE, PortalGrabInput.adjustment(false, true, false, false));
        assertEquals(Action.DISTANCE, PortalGrabInput.adjustment(false, false, true, false));
        assertEquals(Action.ROLL, PortalGrabInput.adjustment(true, true, true, false));
        PortalGrabInput input = new PortalGrabInput();
        assertEquals(0, input.steps(Action.YAW, .75));
        assertEquals(0, input.steps(Action.SIZE, .5));
        assertEquals(1, input.steps(Action.SIZE, .75));
        assertEquals(-1, input.steps(Action.SIZE, -1));
        assertEquals(8, input.steps(Action.YAW, 30));
        assertEquals(0, input.steps(Action.YAW, .1));
    }

    @Test
    public void outlineFollowsTheActualTiltedBoundsAndMarksTheTopAfterARoll() {
        record Segment(Vec3d start, Vec3d end, int color) {}
        var rotation = Quaternion.axisAngleDegrees(Vec3d.UNIT_X, 65).multiply(Quaternion.axisAngleDegrees(Vec3d.UNIT_Z, -105));
        var pose = new PortalPose(new Vec3d(-3.5, 68, 102.25), rotation, 0.25, 7.5);
        var free = new ArrayList<Segment>();
        var locked = new ArrayList<Segment>();
        PortalGrabOutline.draw(pose, false, (a,b,c) -> free.add(new Segment(a,b,c)));
        PortalGrabOutline.draw(pose, true, (a,b,c) -> locked.add(new Segment(a,b,c)));
        assertEquals(6, free.size());
        for (int i = 0; i < 4; i++) {
            var edge = free.get(i);
            assertEquals(edge.end(), free.get((i + 1) % 4).start());
            assertEquals(0, pose.signedDistance(edge.start()), 1e-12);
            assertEquals(i % 2 == 0 ? pose.width() : pose.height(), edge.start().distance(edge.end()), 1e-12);
            assertNotEquals(edge.color(), locked.get(i).color());
        }
        assertEquals(1, pose.v(free.get(4).start()), 1e-12);
        assertEquals(.5, pose.u(free.get(4).end()), 1e-12);
        assertTrue(pose.v(free.get(4).end()) < 1);
        assertEquals(free.get(4).end(), free.get(5).start());
    }

    @Test
    public void outlineBlendsFromItsLastVisiblePositionAndClearsOnCancel() {
        var input = new PortalGrabInput();
        var a = new PortalPose(Vec3d.ZERO, Quaternion.IDENTITY, 2, 4);
        var b = new PortalPose(Vec3d.UNIT_X, Quaternion.axisAngleDegrees(Vec3d.UNIT_Y, 90), 4, 8);
        input.held(true);
        input.outline(a, 0);
        input.outline(b, 50_000_000);
        assertEquals(a.interpolate(b, .5), input.preview(75_000_000));
        input.outline(a, 75_000_000);
        assertEquals(.25, input.preview(100_000_000).center().x(), 1e-12);
        assertSame(a, input.preview(125_000_000));
        input.held(false);
        input.outline(b, 150_000_000);
        assertNull(input.preview(160_000_000));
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
