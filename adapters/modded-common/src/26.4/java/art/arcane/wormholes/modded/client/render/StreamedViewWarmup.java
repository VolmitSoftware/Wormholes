package art.arcane.wormholes.modded.client.render;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The camera an attached streamed view would be drawn from if the viewer turned to face its aperture: same eye, looking
 * at the aperture's centre, with a field of view just wide enough to hold the whole aperture. Selecting the view through
 * it gives every section the aperture can show from this eye, so they are meshed before the aperture first enters the
 * real frustum, whichever way the viewer then turns.
 */
final class StreamedViewWarmup {
    /** Widest vertical field of view the warm camera takes; an eye closer than this to the aperture is past it anyway. */
    static final float WIDEST_FOV = (float) Math.toRadians(170.0D);

    private StreamedViewWarmup() {
    }

    record Facing(CameraRenderState camera, Matrix4f projection) {
    }

    /** {@code eye} looking at {@code aperture}, or null when the eye sits inside the aperture's box. */
    static Facing facing(CameraRenderState root, Vec3 eye, AABB aperture, float aspect, float near, float far) {
        if (aperture.contains(eye)) {
            return null;
        }
        Vec3 center = aperture.getCenter();
        Vector3f direction = new Vector3f((float) (center.x - eye.x), (float) (center.y - eye.y), (float) (center.z - eye.z));
        if (direction.lengthSquared() < 1.0E-8F) {
            return null;
        }
        direction.normalize();
        Vector3f up = Math.abs(direction.y) > 0.999F ? new Vector3f(0.0F, 0.0F, 1.0F) : new Vector3f(0.0F, 1.0F, 0.0F);
        Matrix4f view = new Matrix4f().setLookAlong(direction, up);
        float widest = 0.0F;
        for (int corner = 0; corner < 8; corner++) {
            Vector3f point = view.transformDirection(new Vector3f(
                (float) (((corner & 1) == 0 ? aperture.minX : aperture.maxX) - eye.x),
                (float) (((corner & 2) == 0 ? aperture.minY : aperture.maxY) - eye.y),
                (float) (((corner & 4) == 0 ? aperture.minZ : aperture.maxZ) - eye.z)));
            if (point.z >= 0.0F) {
                widest = WIDEST_FOV;
                break;
            }
            float depth = -point.z;
            widest = Math.max(widest, 2.0F * (float) Math.atan(Math.max(Math.abs(point.x) / aspect, Math.abs(point.y)) / depth));
        }
        Matrix4f projection = new Matrix4f().perspective(Math.min(WIDEST_FOV, widest), aspect, near, far);
        CameraRenderState result = new CameraRenderState();
        result.pos = new Vec3(eye.x, eye.y, eye.z);
        result.blockPos = BlockPos.containing(result.pos);
        result.viewRotationMatrix = view;
        result.orientation = new Quaternionf().setFromUnnormalized(new Matrix4f(view).invert());
        result.projectionMatrix = projection;
        result.cullFrustum = new Frustum(view, projection);
        result.cullFrustum.prepare(eye.x, eye.y, eye.z);
        result.cameraEntityPartialTicks = root.cameraEntityPartialTicks;
        result.fogData = root.fogData;
        result.fogType = root.fogType;
        result.entityRenderState = root.entityRenderState;
        result.depthFar = root.depthFar;
        result.initialized = true;
        result.isFirstPerson = root.isFirstPerson;
        result.hudFov = root.hudFov;
        return new Facing(result, projection);
    }
}
