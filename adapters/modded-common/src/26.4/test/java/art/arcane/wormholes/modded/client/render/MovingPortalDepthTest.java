package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.render.ViewStyle;
import art.arcane.optics.shape.ShapeDescriptor;
import art.arcane.optics.stream.EnvironmentState;
import art.arcane.optics.stream.ViewStreamMessage.PortalAffine;
import art.arcane.optics.transform.Affine;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.PortalOpening;
import art.arcane.wormholes.modded.client.WormholesClientConfig.OpenAnimation;
import java.lang.reflect.Field;
import java.util.List;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

public class MovingPortalDepthTest extends MinecraftTestBase {
    private static final ApertureDescriptor WALL = new ApertureDescriptor(0, 0, 0, Face.S.ordinal(), true, 0, false, 4, 4,
        new long[] {65535L}, ShapeDescriptor.FULL, 0, 0, 1, 16, 0, 0, 0, 0, 0, 0, 0, 0.0, 0, 1, List.of());

    private static Field field(Object object, String name) throws ReflectiveOperationException {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @Test
    public void aRotatedDoorUsesLocalQuadsOnlyAfterTheOpeningCompletes() throws ReflectiveOperationException {
        Object portal = portal(Affine.rotation(Vec3d.UNIT_Y, 1.2));
        var shaped = portal.getClass().getDeclaredMethod("shaped");
        shaped.setAccessible(true);
        assertFalse((boolean) shaped.invoke(portal));
        field(portal, "opening").set(portal, new PortalOpening.Frame(OpenAnimation.TEAR, 4));
        assertTrue((boolean) shaped.invoke(portal));
        field(portal, "opening").set(portal, PortalOpening.Frame.OPEN);
        assertFalse((boolean) shaped.invoke(portal));
    }

    @Test
    public void restoredEntranceCameraCannotChangeDepthOfTiltedOrReflectedCaptures() throws ReflectiveOperationException {
        var constructor = ClientPortalRenderer.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        ClientPortalRenderer renderer = constructor.newInstance();
        Matrix4f lens = (Matrix4f) field(renderer, "frameProjection").get(renderer);
        CameraRenderState entrance = new CameraRenderState();
        entrance.pos = new Vec3(23.25, 71.5, 8.0);
        entrance.viewRotationMatrix = new Matrix4f();
        field(renderer, "camera").set(renderer, entrance);
        try (var access = mockStatic(ClientRenderAccess.class)) {
            access.when(ClientRenderAccess::reversedDepth).thenReturn(true);
            for (boolean zero : new boolean[] {true, false}) {
                access.when(ClientRenderAccess::zeroToOneDepth).thenReturn(zero);
                lens.setPerspective(1.1f, 1.7f, 512, 0.05f, zero);
                for (double scale : new double[] {0.125, 1.0, 8.0}) {
                    for (double angle : new double[] {-1.54, -.45, 0, .61, 1.54}) {
                        Affine toRoot = Affine.translation(-47.25, 7, 3).compose(Affine.rotation(Vec3d.UNIT_X, .52))
                            .compose(Affine.rotation(Vec3d.UNIT_Y, angle)).compose(Affine.scale(-scale, scale, scale));
                        Object portal = portal(toRoot);
                        field(portal, "camera").set(portal, entrance);
                        field(portal, "contentCamera").set(portal, ClientPortalRenderer.transformedCamera(entrance, PortalProjection.matrix(toRoot), lens));
                        var clipped = ClientPortalRenderer.class.getDeclaredMethod("clippedProjection", portal.getClass());
                        clipped.setAccessible(true);
                        Matrix4f actual = (Matrix4f) clipped.invoke(renderer, portal);
                        Matrix4f restore = new Matrix4f(lens).mul(actual.invert());
                        // Entrance plane passes through the central ray four blocks ahead. Obtain the
                        // captured Z independently from its physical tilt in entrance coordinates.
                        Matrix4f expected = PortalProjection.clip(lens, entrance.viewRotationMatrix,
                            new Vector4f(0.6f, 0, 0.8f, 3.2f), zero);
                        for (float distance : new float[] {4.1f, 8, 23, 128}) {
                            Vector4f point = new Vector4f(-.12f, .33f, -distance, 1);
                            Vector4f result = restore.transform(expected.transform(new Vector4f(point)));
                            Vector4f root = lens.transform(point);
                            assertEquals(root.z / root.w, result.z / result.w, 2e-6);
                        }
                    }
                }
            }
        }
    }

    private static Object portal(Affine toRoot) throws ReflectiveOperationException {
        PortalScene scene = mock(PortalScene.class);
        EnvironmentState environment = mock(EnvironmentState.class);
        when(environment.transform()).thenReturn(OpticTransform.IDENTITY);
        when(scene.environment()).thenReturn(environment);
        when(scene.style()).thenReturn(ViewStyle.NONE);
        when(scene.geometry()).thenReturn(WALL);
        Affine placement = Affine.translation(23.25, 71.5, 4).compose(Affine.rotation(Vec3d.UNIT_Y, Math.atan2(.6, .8)));
        when(scene.affine()).thenReturn(new PortalAffine(1, 4, placement, toRoot.inverse(), ShapeDescriptor.FULL));
        Class<?> type = Class.forName(ClientPortalRenderer.class.getName() + "$Portal");
        var create = type.getDeclaredConstructor(int.class, PortalScene.class);
        create.setAccessible(true);
        Object portal = create.newInstance(1, scene);
        var update = type.getDeclaredMethod("updateAffine");
        update.setAccessible(true);
        update.invoke(portal);
        return portal;
    }
}
