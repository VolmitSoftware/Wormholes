package art.arcane.optics.gravity;

import art.arcane.optics.crossing.GravityEase;
import art.arcane.optics.crossing.GravityFrame;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.math.Face;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

public class MinecraftGravityLookTest extends GravityTestBase {
    private static final GravityFrame SIDEWAYS = new GravityFrame(AxisPermutation.of(Face.D, Face.E, Face.S));

    @Test
    public void returningToWorldGravityWithKeepLookPreservesGlobalLookAndWorldMotion() {
        Entity entity = entity(SIDEWAYS);
        Vec3 expected = MinecraftGravity.world(SIDEWAYS, lookVector(30.0F, -15.0F));

        GravityRuntime.present(entity, GravityFrame.WORLD, GravityRuntime.KEEP_LOOK);

        ArgumentCaptor<Float> yaw = ArgumentCaptor.forClass(Float.class);
        ArgumentCaptor<Float> pitch = ArgumentCaptor.forClass(Float.class);
        verify(entity).setYRot(yaw.capture());
        verify(entity).setXRot(pitch.capture());
        Vec3 actual = lookVector(yaw.getValue(), pitch.getValue());
        assertEquals(expected.x, actual.x, 1.0E-4D);
        assertEquals(expected.y, actual.y, 1.0E-4D);
        assertEquals(expected.z, actual.z, 1.0E-4D);
        verify((GravityHolder) entity).opticsGravity(GravityFrame.WORLD);
        verify(entity, never()).setDeltaMovement(any(Vec3.class));
        verify(entity, never()).setPos(any(Vec3.class));
    }

    @Test
    public void turningIntoAFrameWithKeepLookKeepsTheWorldLook() {
        Entity entity = entity(GravityFrame.WORLD);
        Vec3 expected = lookVector(30.0F, -15.0F);

        GravityRuntime.present(entity, SIDEWAYS, GravityRuntime.KEEP_LOOK);

        ArgumentCaptor<Float> yaw = ArgumentCaptor.forClass(Float.class);
        ArgumentCaptor<Float> pitch = ArgumentCaptor.forClass(Float.class);
        verify(entity).setYRot(yaw.capture());
        verify(entity).setXRot(pitch.capture());
        Vec3 actual = MinecraftGravity.world(SIDEWAYS, lookVector(yaw.getValue(), pitch.getValue()));
        assertEquals(expected.x, actual.x, 1.0E-4D);
        assertEquals(expected.y, actual.y, 1.0E-4D);
        assertEquals(expected.z, actual.z, 1.0E-4D);
    }

    @Test
    public void presentingWithoutKeepLookLeavesRotationAlone() {
        Entity entity = entity(SIDEWAYS);

        GravityRuntime.present(entity, GravityFrame.WORLD, 0);

        verify(entity, never()).setYRot(any(Float.class));
        verify((GravityHolder) entity).opticsGravity(GravityFrame.WORLD);
        verify((GravityHolder) entity).opticsGravityEase(any(GravityEase.class));
    }

    @Test
    public void presentingTheCurrentFrameDoesNothing() {
        Entity entity = entity(SIDEWAYS);

        assertFalse(GravityRuntime.present(entity, SIDEWAYS, GravityRuntime.KEEP_LOOK));
        verify((GravityHolder) entity, never()).opticsGravity(any(GravityFrame.class));
    }

    private static Entity entity(GravityFrame frame) {
        Entity entity = mock(Entity.class, withSettings().extraInterfaces(GravityHolder.class));
        when(((GravityHolder) entity).opticsGravity()).thenReturn(frame);
        when(entity.getYRot()).thenReturn(30.0F);
        when(entity.getXRot()).thenReturn(-15.0F);
        when(entity.level()).thenReturn(mock(Level.class));
        when(entity.position()).thenReturn(new Vec3(7.0D, 70.0D, -3.0D));
        when(entity.getPose()).thenReturn(Pose.STANDING);
        when(entity.getDimensions(Pose.STANDING)).thenReturn(EntityDimensions.scalable(0.6F, 1.8F));
        entity.yRotO = 22.0F;
        entity.xRotO = -13.0F;
        return entity;
    }
}
