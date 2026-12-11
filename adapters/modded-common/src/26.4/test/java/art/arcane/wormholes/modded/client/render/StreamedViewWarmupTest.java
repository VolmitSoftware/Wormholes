package art.arcane.wormholes.modded.client.render;

import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class StreamedViewWarmupTest {
    private static final float ASPECT = 16.0F / 9.0F;

    @Test
    public void facingLooksAtAnApertureBehindTheRootCamera() {
        CameraRenderState root = root(new Vec3(0.5D, 100.0D, 0.5D));
        StreamedViewWarmup.Facing facing = StreamedViewWarmup.facing(root, root.pos, new AABB(-1.0D, 99.0D, 20.0D, 2.0D, 102.0D, 20.1D), ASPECT, 0.05F, 256.0F);
        Vector3f forward = new Matrix4f(facing.camera().viewRotationMatrix).transformDirection(new Vector3f(0.0F, 0.0F, 1.0F));
        assertEquals(-1.0F, forward.z, 1.0E-3F);
        assertTrue(facing.camera().cullFrustum.isVisible(new AABB(-1.0D, 99.0D, 20.0D, 2.0D, 102.0D, 20.1D)));
        assertFalse(facing.camera().cullFrustum.isVisible(new AABB(0.0D, 99.5D, -20.0D, 1.0D, 100.5D, -19.0D)));
        assertEquals(root.pos, facing.camera().pos);
    }

    @Test
    public void aNearApertureWidensTheViewToHoldEveryCorner() {
        AABB aperture = new AABB(-1.5D, 98.5D, 1.0D, 2.5D, 102.5D, 1.1D);
        StreamedViewWarmup.Facing facing = StreamedViewWarmup.facing(root(new Vec3(0.5D, 100.5D, 0.5D)), new Vec3(0.5D, 100.5D, 0.5D), aperture, ASPECT, 0.05F, 256.0F);
        for (int corner = 0; corner < 8; corner++) {
            double x = (corner & 1) == 0 ? aperture.minX : aperture.maxX;
            double y = (corner & 2) == 0 ? aperture.minY : aperture.maxY;
            double z = (corner & 4) == 0 ? aperture.minZ : aperture.maxZ;
            assertTrue("corner " + corner, facing.camera().cullFrustum.isVisible(new AABB(x - 0.01D, y - 0.01D, z - 0.01D, x + 0.01D, y + 0.01D, z + 0.01D)));
        }
        assertTrue(facing.camera().cullFrustum.isVisible(new AABB(-30.0D, 130.0D, 40.0D, -29.0D, 131.0D, 41.0D)));
    }

    @Test
    public void facingStraightDownKeepsAUsableUpAxis() {
        StreamedViewWarmup.Facing facing = StreamedViewWarmup.facing(root(new Vec3(0.0D, 100.0D, 0.0D)), new Vec3(0.0D, 100.0D, 0.0D),
            new AABB(-0.5D, 49.5D, -0.5D, 0.5D, 50.5D, 0.5D), ASPECT, 0.05F, 256.0F);
        assertTrue(facing.camera().cullFrustum.isVisible(new AABB(-0.5D, 49.5D, -0.5D, 0.5D, 50.5D, 0.5D)));
    }

    @Test
    public void anEyeInsideTheApertureHasNoFacing() {
        assertNull(StreamedViewWarmup.facing(root(new Vec3(1.0D, 2.0D, 3.0D)), new Vec3(1.0D, 2.0D, 3.0D), new AABB(0.0D, 1.0D, 2.9D, 2.0D, 3.0D, 3.1D), ASPECT, 0.05F, 256.0F));
    }

    private static CameraRenderState root(Vec3 position) {
        CameraRenderState camera = new CameraRenderState();
        camera.pos = position;
        camera.viewRotationMatrix = new Matrix4f();
        return camera;
    }
}
