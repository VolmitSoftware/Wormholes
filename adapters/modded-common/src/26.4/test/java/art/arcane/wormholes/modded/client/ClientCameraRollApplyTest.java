package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.mixin.client.CameraPoseAccess;
import net.minecraft.client.Camera;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.Test;
import org.mockito.InOrder;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class ClientCameraRollApplyTest extends MinecraftTestBase {
    @Test
    public void applyingTheRollReorientsTheWholeCameraAndItsCullingView() {
        Quaternionf rotation = new Quaternionf().rotationYXZ((float) Math.toRadians(150.0F), (float) Math.toRadians(-20.0F), 0.0F);
        Quaternionf level = new Quaternionf(rotation);
        Camera camera = mock(Camera.class, withSettings().extraInterfaces(CameraPoseAccess.class, CameraOrientationAccess.class));
        CameraPoseAccess pose = (CameraPoseAccess) camera;
        when(camera.rotation()).thenReturn(rotation);
        doAnswer(invocation -> {
            rotation.set(invocation.<Quaternionf>getArgument(0));
            return null;
        }).when((CameraOrientationAccess) camera).wormholes$orientation(any(Quaternionf.class));
        ClientCameraRoll roll = new ClientCameraRoll();
        roll.start(90.0F, 0.35D, 1_000L);

        roll.apply(camera, 1_000L);

        Quaternionf expected = new Quaternionf(level).rotateZ((float) Math.toRadians(-90.0F));
        assertBasis(expected, rotation);
        InOrder order = inOrder(camera);
        order.verify((CameraOrientationAccess) camera).wormholes$orientation(any(Quaternionf.class));
        order.verify(pose).wormholes$cullFrustum();
    }

    private static void assertBasis(Quaternionf expected, Quaternionf actual) {
        for (Vector3f axis : new Vector3f[] {new Vector3f(0.0F, 0.0F, -1.0F), new Vector3f(0.0F, 1.0F, 0.0F), new Vector3f(-1.0F, 0.0F, 0.0F)}) {
            Vector3f wanted = new Vector3f(axis).rotate(expected);
            Vector3f observed = new Vector3f(axis).rotate(actual);
            assertEquals(wanted.x, observed.x, 1.0E-5F);
            assertEquals(wanted.y, observed.y, 1.0E-5F);
            assertEquals(wanted.z, observed.z, 1.0E-5F);
        }
    }
}
