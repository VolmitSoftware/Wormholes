package art.arcane.wormholes.modded.client.render;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.Assert.*;

public class MetalPortalShadowTest {
    private final ByteBuffer data = ByteBuffer.allocateDirect(1088).order(ByteOrder.nativeOrder());
    private final MetalPortalShadow shadow = new MetalPortalShadow();

    @Test
    public void movingTheEyePreservesTheCasterTexelAcrossARotatedExit() {
        Vec3 start = new Vec3(25000000.25, 64, -25000000.5);
        Matrix4f mapping = new Matrix4f().rotateY(1.3f).scale(2).setTranslation(20000, -72, 40000);
        data.putFloat(64 + 528, 0.6f).putFloat(64 + 532, 0.8f);
        assertTrue(shadow.prepare(data, 64, mapping, start, 3));
        Vector3f caster = shadow.casterProjection().transformPosition(new Vector3f(4, -1, 3));
        assertFalse(shadow.prepare(data, 64, mapping, start.add(1, 0.25, -2), 3));
        Vector3f view = mapping.transformDirection(new Vector3f(3, -1.25f, 5));
        Vector3f sample = new Matrix4f().set(64 + 320, data).transformPosition(view);
        assertTrue(caster.equals(sample, 1e-5f));
        assertEquals(0.6f, data.getFloat(64 + 528), 0);
    }

    @Test
    public void verticalLightIsFiniteAndCloserCastersHaveGreaterDepth() {
        Matrix4f axes = new Matrix4f();
        data.putFloat(64 + 532, 1);
        assertTrue(shadow.prepare(data, 64, axes, Vec3.ZERO, 1));
        Matrix4f light = shadow.casterProjection();
        assertTrue(light.isFinite());
        assertTrue(light.transformPosition(new Vector3f(0, 2, 0)).z > light.transformPosition(new Vector3f()).z);
        assertFalse(shadow.prepare(data, 64, axes, Vec3.ZERO, 1));
        assertTrue(shadow.prepare(data, 64, axes, Vec3.ZERO, 2));
        data.putFloat(64 + 528, 0.01f);
        assertTrue(shadow.prepare(data, 64, axes, Vec3.ZERO, 2));
        assertTrue(shadow.prepare(data, 64, axes, new Vec3(9, 0, 0), 2));
        assertTrue(shadow.prepare(data, 64, axes.rotateY(1), new Vec3(9, 0, 0), 2));
    }
}
