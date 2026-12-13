package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.Face;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class StreamedViewWarmupTest {
    private static final float ASPECT = 16.0F / 9.0F;
    private static final Vec3 TOWARD_NORTH = new Vec3(0.0D, 0.0D, -1.0D);
    private static final Vec3 TOWARD_SOUTH = new Vec3(0.0D, 0.0D, 1.0D);

    @Test
    public void facingLooksAtAnApertureBehindTheRootCamera() {
        CameraRenderState root = root(new Vec3(0.5D, 100.0D, 0.5D));
        StreamedViewWarmup.Facing facing = StreamedViewWarmup.facing(root, root.pos, new AABB(-1.0D, 99.0D, 20.0D, 2.0D, 102.0D, 20.1D), TOWARD_NORTH);
        Vector3f forward = new Matrix4f(facing.camera().viewRotationMatrix).transformDirection(new Vector3f(0.0F, 0.0F, 1.0F));
        assertEquals(-1.0F, forward.z, 1.0E-3F);
        assertTrue(facing.camera().cullFrustum.isVisible(new AABB(-1.0D, 99.0D, 20.0D, 2.0D, 102.0D, 20.1D)));
        assertFalse(facing.camera().cullFrustum.isVisible(new AABB(0.0D, 99.5D, -20.0D, 1.0D, 100.5D, -19.0D)));
        assertEquals(root.pos, facing.camera().pos);
    }

    @Test
    public void aNearApertureWidensTheViewToHoldEveryCorner() {
        AABB aperture = new AABB(-1.5D, 98.5D, 1.0D, 2.5D, 102.5D, 1.1D);
        StreamedViewWarmup.Facing facing = StreamedViewWarmup.facing(root(new Vec3(0.5D, 100.5D, 0.5D)), new Vec3(0.5D, 100.5D, 0.5D), aperture, TOWARD_NORTH);
        for (int corner = 0; corner < 8; corner++) {
            double x = (corner & 1) == 0 ? aperture.minX : aperture.maxX;
            double y = (corner & 2) == 0 ? aperture.minY : aperture.maxY;
            double z = (corner & 4) == 0 ? aperture.minZ : aperture.maxZ;
            assertTrue("corner " + corner, facing.camera().cullFrustum.isVisible(new AABB(x - 0.01D, y - 0.01D, z - 0.01D, x + 0.01D, y + 0.01D, z + 0.01D)));
        }
        assertTrue(facing.camera().cullFrustum.isVisible(new AABB(-30.0D, 130.0D, 40.0D, -29.0D, 131.0D, 41.0D)));
    }

    @Test
    public void facingKeepsTheRootDepthRangeSoAnApertureJustPastTheNearPlaneStaysOnScreen() {
        Vec3 eye = new Vec3(0.5D, 100.5D, 20.11D);
        CameraRenderState root = root(eye);
        StreamedViewWarmup.Facing facing = StreamedViewWarmup.facing(root, eye, new AABB(-1.0D, 99.0D, 19.99D, 2.0D, 102.0D, 20.01D), TOWARD_SOUTH);
        Vector4f near = facing.projection().transform(new Vector4f(0.0F, 0.0F, -0.06F, 1.0F));
        assertTrue("clip z " + near.z + " w " + near.w, near.z >= 0.0F && near.z <= near.w);
        Vector4f far = facing.projection().transform(new Vector4f(0.0F, 0.0F, -200.0F, 1.0F));
        assertTrue("clip z " + far.z + " w " + far.w, far.z >= 0.0F && far.z <= far.w);
        assertTrue(near.z / near.w > far.z / far.w);
    }

    @Test
    public void anEyeJustOutOfTheApertureSelectsEverythingAnEyeFartherOutCanSeeThroughIt() {
        AABB aperture = new AABB(0.0D, 91.0D, 0.49D, 2.0D, 94.0D, 0.51D);
        Vec3 arrival = new Vec3(1.0D, 91.62D, 0.61D);
        StreamedViewWarmup.Facing facing = StreamedViewWarmup.facing(root(arrival), arrival, aperture, TOWARD_SOUTH);
        assertTrue(facing.camera().cullFrustum.isVisible(new AABB(-160.0D, 112.0D, -16.0D, -144.0D, 128.0D, 0.0D)));
        assertTrue(facing.camera().cullFrustum.isVisible(new AABB(144.0D, 112.0D, -16.0D, 160.0D, 128.0D, 0.0D)));
        assertFalse(facing.camera().cullFrustum.isVisible(new AABB(0.0D, 100.0D, 16.0D, 16.0D, 116.0D, 32.0D)));
        for (double out = 0.7D; out < 3.0D; out += 0.3D) {
            Vec3 farther = new Vec3(1.0D, 91.62D, out);
            Vec3 through = new Vec3(1.9D, 93.9D, 0.5D).subtract(farther).normalize();
            Vec3 seen = farther.add(through.scale((farther.z + 40.0D) / -through.z));
            assertTrue("seen from z " + out, facing.camera().cullFrustum.isVisible(new AABB(seen.x - 0.5D, seen.y - 0.5D, seen.z - 0.5D, seen.x + 0.5D, seen.y + 0.5D, seen.z + 0.5D)));
        }
    }

    @Test
    public void aCrossingSelectsWhatAnEyeAnywhereBetweenTheApertureAndItsArrivalCanSee() {
        AABB aperture = new AABB(-0.01D, 89.99D, 0.49D, 2.01D, 93.01D, 0.51D);
        Vec3 arrival = new Vec3(1.0D, 91.62D, 0.61D);
        AABB beside = new AABB(47.0D, 79.0D, -1.0D, 65.0D, 97.0D, 17.0D);
        assertFalse(StreamedViewWarmup.facing(root(arrival), arrival, aperture, TOWARD_SOUTH).camera().cullFrustum.isVisible(beside));
        Vec3 swapped = new Vec3(1.0D, 91.62D, 0.524D);
        assertTrue(StreamedViewWarmup.facing(root(swapped), swapped, aperture, TOWARD_SOUTH).camera().cullFrustum.isVisible(beside));
        StreamedViewWarmup.Facing crossing = StreamedViewWarmup.crossing(root(arrival), arrival, aperture, TOWARD_SOUTH);
        assertTrue(crossing.camera().cullFrustum.isVisible(beside));
        assertTrue(crossing.camera().cullFrustum.isVisible(new AABB(-305.0D, -1.0D, -17.0D, -287.0D, 17.0D, 1.0D)));
        assertFalse(crossing.camera().cullFrustum.isVisible(new AABB(-1.0D, 79.0D, 15.0D, 17.0D, 97.0D, 33.0D)));
    }

    @Test
    public void facingStraightDownKeepsAUsableUpAxis() {
        StreamedViewWarmup.Facing facing = StreamedViewWarmup.facing(root(new Vec3(0.0D, 100.0D, 0.0D)), new Vec3(0.0D, 100.0D, 0.0D),
            new AABB(-0.5D, 49.5D, -0.5D, 0.5D, 50.5D, 0.5D), new Vec3(0.0D, 1.0D, 0.0D));
        assertTrue(facing.camera().cullFrustum.isVisible(new AABB(-0.5D, 49.5D, -0.5D, 0.5D, 50.5D, 0.5D)));
    }

    @Test
    public void anEyeInsideTheApertureHasNoFacing() {
        assertNull(StreamedViewWarmup.facing(root(new Vec3(1.0D, 2.0D, 3.0D)), new Vec3(1.0D, 2.0D, 3.0D), new AABB(0.0D, 1.0D, 2.9D, 2.0D, 3.0D, 3.1D), TOWARD_SOUTH));
    }

    @Test
    public void anArmedCrossingWarmsFromWhereTheEyeComesOutSoTheWholeAperturesReachIsSelected() {
        AABB aperture = new AABB(-1.0D, 99.0D, 19.99D, 2.0D, 102.0D, 20.01D);
        Vec3 approaching = new Vec3(0.5D, 100.5D, 17.0D);
        Vec3 arrival = StreamedViewWarmup.arrival(approaching, 0.0D, 0.0D, 1.0D, -3.0D, aperture, 0.1D);
        assertEquals(0.5D, arrival.x, 1.0E-9D);
        assertEquals(100.5D, arrival.y, 1.0E-9D);
        assertEquals(20.11D, arrival.z, 1.0E-9D);
        assertEquals(arrival, StreamedViewWarmup.arrival(new Vec3(0.5D, 100.5D, 23.0D), 0.0D, 0.0D, 1.0D, 3.0D, aperture, 0.1D));
        AABB oblique = new AABB(-61.0D, 100.0D, 0.0D, -60.0D, 101.0D, 1.0D);
        Vec3 mirroredEye = new Vec3(0.5D, 100.5D, 23.0D);
        StreamedViewWarmup.Facing mirrored = StreamedViewWarmup.facing(root(mirroredEye), mirroredEye, aperture, TOWARD_SOUTH);
        assertFalse(mirrored.camera().cullFrustum.isVisible(oblique));
        StreamedViewWarmup.Facing facing = StreamedViewWarmup.facing(root(arrival), arrival, aperture, TOWARD_SOUTH);
        assertTrue(facing.camera().cullFrustum.isVisible(oblique));
    }

    @Test
    public void anArrivalThroughATiltedApertureClearsItsWholeBox() {
        AABB aperture = new AABB(0.0D, 0.0D, 0.0D, 4.0D, 4.0D, 4.0D);
        double unit = Math.sqrt(0.5D);
        Vec3 arrival = StreamedViewWarmup.arrival(new Vec3(1.0D, 2.0D, 1.0D), unit, 0.0D, unit, -0.5D, aperture, 0.1D);
        assertFalse(aperture.contains(arrival));
        assertEquals(2.0D, arrival.y, 1.0E-9D);
        assertEquals(arrival.x, arrival.z, 1.0E-9D);
    }

    @Test
    public void anEyeThatDoesNotPassThroughTheApertureHasNoArrival() {
        AABB aperture = new AABB(-1.0D, 99.0D, 19.99D, 2.0D, 102.0D, 20.01D);
        assertNull(StreamedViewWarmup.arrival(new Vec3(30.5D, 100.5D, 17.0D), 0.0D, 0.0D, 1.0D, -3.0D, aperture, 0.1D));
    }

    @Test
    public void aCarriedCameraLooksWhereTheViewerWillLookAfterTheSwap() {
        CameraRenderState root = root(new Vec3(0.5D, 100.5D, 5.0D));
        root.projectionMatrix = new Matrix4f().perspective((float) Math.toRadians(70.0D), ASPECT, 0.05F, 256.0F);
        Vec3 arrival = new Vec3(0.5D, 100.5D, -40.0D);
        OpticTransform turned = OpticTransform.of(AxisPermutation.of(Face.W, Face.U, Face.N), 0.0D, 0.0D, 0.0D);
        StreamedViewWarmup.Facing carried = StreamedViewWarmup.carried(root, arrival, turned);
        assertEquals(arrival, carried.camera().pos);
        assertTrue(carried.camera().cullFrustum.isVisible(new AABB(0.0D, 100.0D, -20.0D, 1.0D, 101.0D, -19.0D)));
        assertFalse(carried.camera().cullFrustum.isVisible(new AABB(0.0D, 100.0D, -60.0D, 1.0D, 101.0D, -59.0D)));
        assertFalse(carried.camera().cullFrustum.isVisible(new AABB(-40.0D, 100.0D, -21.0D, -39.0D, 101.0D, -20.0D)));
        StreamedViewWarmup.Facing straight = StreamedViewWarmup.carried(root, arrival, OpticTransform.IDENTITY);
        assertTrue(straight.camera().cullFrustum.isVisible(new AABB(0.0D, 100.0D, -60.0D, 1.0D, 101.0D, -59.0D)));
    }

    private static CameraRenderState root(Vec3 position) {
        CameraRenderState camera = new CameraRenderState();
        camera.pos = position;
        camera.viewRotationMatrix = new Matrix4f();
        camera.projectionMatrix = new Matrix4f().perspective((float) Math.toRadians(70.0D), ASPECT, 256.0F, 0.05F, true);
        return camera;
    }
}
