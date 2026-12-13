package art.arcane.wormholes.modded.client.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.renderpearl.api.GpuFormat;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.nio.ByteBuffer;

/** A light-space view of the streamed Overworld. Only the portal's private ShadeFrame is modified. */
final class MetalPortalShadow implements AutoCloseable {
    // ShadeFrame offsets in bytes, relative to the start of the frame inside Portal.
    private static final int SHADOW_VIEW_PROJECTION = 320;
    private static final int LIGHT_DIRECTION = 528;
    private static final int SIZE = 1024;
    private static final float RADIUS = 32;
    private final Matrix4f light = new Matrix4f();
    private final Matrix4f rotation = new Matrix4f();
    private final Vector3f direction = new Vector3f();
    private long version = -1;
    private Vec3 origin;
    private TextureTarget target;

    /** A stationary block must keep the same texel as the eye moves, including far from spawn. */
    boolean prepare(ByteBuffer data, int frame, Matrix4fc mapping, Vec3 eye, long sectionsVersion) {
        int offset = frame + LIGHT_DIRECTION;
        Vector3f sun = new Vector3f(data.getFloat(offset), data.getFloat(offset + 4), data.getFloat(offset + 8));
        Matrix4f axes = new Matrix4f(mapping).setTranslation(0, 0, 0);
        boolean moved = origin == null || origin.distanceToSqr(eye) > 64;
        boolean rebuild = moved || sectionsVersion != version || !rotation.equals(axes)
            || sun.distanceSquared(direction) > 0.003f * 0.003f;
        if (rebuild) {
            version = sectionsVersion;
            if (moved) {
                origin = eye;
            }
            rotation.set(axes);
            direction.set(sun);
            // Positive Z points towards the light. Reversed depth retains the closest caster.
            Vector3f z = sun.normalize();
            Vector3f up = Math.abs(z.z) < 0.95f ? new Vector3f(0, 0, 1) : new Vector3f(0, 1, 0);
            Vector3f x = up.cross(z).normalize();
            Vector3f y = new Vector3f(z).cross(x);
            light.translation(0, 0, 0.5f).scale(1 / RADIUS, 1 / RADIUS, 1 / 128f)
                .mul(new Matrix4f(x.x, y.x, z.x, 0, x.y, y.y, z.y, 0, x.z, y.z, z.z, 0, 0, 0, 0, 1));
        }
        Vector3f delta = rotation.transformDirection(new Vector3f((float) (eye.x - origin.x),
            (float) (eye.y - origin.y), (float) (eye.z - origin.z)));
        new Matrix4f(light).translate(delta).get(frame + SHADOW_VIEW_PROJECTION, data);
        return rebuild;
    }

    Matrix4f casterProjection() {
        return new Matrix4f(light).mul(rotation);
    }

    Vec3 origin() {
        return origin;
    }

    TextureTarget target() {
        if (target == null) {
            target = new TextureTarget("Wormholes Overworld shadow", SIZE, SIZE, GpuFormat.R32_FLOAT, GpuFormat.D32_FLOAT);
        }
        return target;
    }

    @Override
    public void close() {
        if (target != null) {
            target.destroyBuffers();
            target = null;
        }
        origin = null;
    }
}
