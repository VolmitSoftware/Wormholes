package art.arcane.optics.gravity.client;

import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.crossing.GravityRotations;
import art.arcane.optics.gravity.MinecraftGravity;
import art.arcane.optics.math.Face;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class GravityViewProbeTest {
    private static final double TOLERANCE = 1.0E-9D;
    private static final double EYE = 1.62D;
    private static final double SPREAD = 0.6D * 0.8D;

    @Test
    public void worldFrameKeepsVanillaSamples() {
        Vec3 feet = new Vec3(3.5D, 64.0D, -7.5D);
        Vec3 eye = feet.add(0.0D, EYE, 0.0D);
        Vec3 point = GravityViewProbe.point(GravityFrame.WORLD, feet, eye.y, eye, feet.x + 0.24D, eye.y - 0.05D, feet.z - 0.24D);
        assertVector(new Vec3(3.74D, 65.57D, -7.74D), point);
    }

    @Test
    public void everyFrameSamplesAroundTheEyeAndNeverInsideTheSupportBlock() {
        for (int index = 0; index < GravityRotations.COUNT; index++) {
            GravityFrame frame = GravityRotations.frame(index);
            Face down = frame.down();
            Vec3 feet = new Vec3(0.5D, 0.5D, 0.5D).add(down.x() * 0.5D, down.y() * 0.5D, down.z() * 0.5D);
            Vec3 eye = MinecraftGravity.eye(frame, feet, EYE);
            double eyeY = eye.y;
            for (int sample = 0; sample < 8; sample++) {
                Vec3 offset = new Vec3((sample % 2 - 0.5D) * SPREAD, ((sample >> 1) % 2 - 0.5D) * 0.1D, ((sample >> 2) % 2 - 0.5D) * SPREAD);
                Vec3 point = GravityViewProbe.point(frame, feet, eyeY, eye, feet.x + offset.x, eyeY + offset.y, feet.z + offset.z);
                assertVector(offset, MinecraftGravity.local(frame, point.subtract(eye)));
                Vec3 support = new Vec3(0.5D, 0.5D, 0.5D).add(down.x(), down.y(), down.z());
                assertFalse("frame " + index + " samples the support block",
                    Math.abs(point.x - support.x) < 0.5D && Math.abs(point.y - support.y) < 0.5D && Math.abs(point.z - support.z) < 0.5D);
            }
        }
    }

    private static void assertVector(Vec3 expected, Vec3 actual) {
        assertEquals(expected.x, actual.x, TOLERANCE);
        assertEquals(expected.y, actual.y, TOLERANCE);
        assertEquals(expected.z, actual.z, TOLERANCE);
    }
}
