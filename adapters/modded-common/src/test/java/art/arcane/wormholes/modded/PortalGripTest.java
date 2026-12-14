package art.arcane.wormholes.modded;

import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.transform.Quaternion;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import org.junit.Test;

import java.util.Random;

import static org.junit.Assert.*;

public class PortalGripTest {
    private static final PortalPose WALL = new PortalPose(Vec3d.ZERO, Quaternion.IDENTITY, 3, 4);

    private static PortalGrab.Grip grip(PortalPose pose, double u, double v) {
        var origin = pose.point(u, v).add(pose.normal().multiply(5));
        return new PortalGrab.Grip(pose, pose.pick(origin, pose.normal().negate(), 16));
    }

    @Test
    public void walkingAroundBothSidesKeepsThePickedPointAndFacesTheCamera() {
        var grip = grip(WALL, .15, .78);
        var random = new Random(17936);
        for (int i = 0; i < 2048; i++) {
            var ray = new Vec3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize();
            var eye = new Vec3d(-10 + i * .04, 80, -28);
            var pose = grip.follow(eye, ray, 0, false);
            assertEquals(-1, pose.normal().dot(ray), 1e-12);
            assertEquals(0, pose.point(.15, .78).distance(eye.add(ray.multiply(5))), 1e-10);
            assertTrue(pose.signedDistance(eye) > 0);
            assertSame(pose, grip.follow(eye, ray, 0, false));
        }
    }

    @Test
    public void oddAndEvenEdgesAlignOnEveryFaceAtNegativeAndPositiveCoordinates() {
        for (var face : Face.values()) {
            var grip = grip(WALL, .5, .5);
            for (var center : new Vec3d[]{new Vec3d(-4.12, -8.69, -3.3), new Vec3d(1.29, 2.86, 9.01)}) {
                Vec3d ray = face.toVector().negate();
                var eye = center.subtract(ray.multiply(5));
                var pose = grip.follow(eye, ray, 90, true);
                assertEquals(1, pose.normal().dot(face.toVector()), 1e-12);
                for (int axis = 0; axis < 3; axis++) {
                    double c = center.component(axis);
                    double expected = face.axisIndex() == axis ? Math.round(c * 2) * .5
                        : Math.abs(pose.right().component(axis)) > .5 ? Math.floor(c) + .5 : Math.round(c);
                    assertEquals(expected, pose.center().component(axis), 0);
                }
                assertEquals(12, PortalFootprint.cells(pose).size());
            }
        }
    }

    @Test
    public void gridPreviewDoesNotAlterDistanceSizeOrManualTrim() {
        var grip = grip(WALL, .23, .67);
        var eye = new Vec3d(1.4, 120, -1.2);
        Vec3d ray = new Vec3d(-.37, .51, -.74);
        grip.adjust(Action.SIZE, 3);
        grip.adjust(Action.PITCH, -1);
        grip.adjust(Action.YAW, 3);
        grip.adjust(Action.ROLL, 4);
        var free = grip.follow(eye, ray, 0, false);
        var snapped = grip.follow(eye, ray, 0, true);
        assertEquals(free.width(), snapped.width(), 0);
        assertEquals(free.height(), snapped.height(), 0);
        assertEquals(1, snapped.normal().dot(Vec3d.UNIT_Z), 1e-12);
        for (int i = 0; i < 3; i++) {
            double c = snapped.center().component(i);
            assertEquals(Math.rint(c * 2), c * 2, 0);
        }
        assertEquals(free, grip.follow(eye, ray, 0, false));
    }

    @Test
    public void ceilingAndFloorRespectThePlayersYawAtVerticalPitch() {
        var grip = grip(WALL, .5, .5);
        for (int sign : new int[] {-1, 1}) {
            Vec3d ray = Vec3d.UNIT_Y.multiply(sign);
            for (boolean snap : new boolean[] {true, false}) {
                var pose = grip.follow(Vec3d.ZERO, ray, 90, snap);
                assertEquals(-sign, pose.normal().y(), 1e-12);
                assertEquals(sign, pose.up().x(), 1e-12);
                assertEquals(-sign, grip.follow(Vec3d.ZERO, ray, -90, snap).up().x(), 1e-12);
            }
        }
    }

    @Test
    public void quarterRollSwapsTheGridParityWithoutChangingFacing() {
        var grip = grip(WALL, .5, .5);
        grip.adjust(Action.ROLL, 8);
        grip.adjust(Action.ROLL, 8);
        grip.adjust(Action.ROLL, 2);
        var pose = grip.follow(new Vec3d(2.13, 67.22, 9.24), Vec3d.UNIT_Z.negate(), 180, true);
        assertEquals(new Vec3d(2, 67.5, 4), pose.center());
        assertEquals(1, pose.normal().z(), 1e-12);
        assertEquals(-1, pose.up().x(), 1e-12);
    }
}
