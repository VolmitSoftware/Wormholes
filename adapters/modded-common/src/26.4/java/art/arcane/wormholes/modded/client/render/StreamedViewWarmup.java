package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.math.Vec3d;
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
 * straight into the aperture plane, with a window that just holds the aperture's box. Selecting the view through it gives
 * every section the aperture can show from this eye, and from any eye farther out along the same normal, so they are
 * meshed before the aperture first enters the real frustum, whichever way the viewer then turns or walks away.
 */
final class StreamedViewWarmup {
    /** A box corner at or behind the eye's own plane, or seen from the aperture plane, counts as lying this far in front of the eye. */
    private static final float NEAREST_CORNER = 1.0E-3F;

    private StreamedViewWarmup() {
    }

    record Facing(CameraRenderState camera, Matrix4f projection) {
    }

    /**
     * Where an eye carried through an armed crossing comes out: the point on the aperture plane nearest {@code eye}, moved
     * along the unit {@code normal} (pointing to the side the view is seen from) to {@code clearance} outside {@code aperture}'s
     * box, past the near plane it is drawn with.
     * The view seen from there holds everything the first frame after the swap can show, wherever the approach starts.
     * {@code distance} is the eye's signed distance from the plane along {@code normal}. Null when that plane point lies
     * outside the aperture's box, so the eye does not come out of this aperture.
     */
    static Vec3 arrival(Vec3 eye, double normalX, double normalY, double normalZ, double distance, AABB aperture, double clearance) {
        double x = eye.x - normalX * distance;
        double y = eye.y - normalY * distance;
        double z = eye.z - normalZ * distance;
        if (x < aperture.minX || x > aperture.maxX || y < aperture.minY || y > aperture.maxY || z < aperture.minZ || z > aperture.maxZ) {
            return null;
        }
        double exit = Double.POSITIVE_INFINITY;
        exit = Math.min(exit, slabExit(x, normalX, aperture.minX, aperture.maxX));
        exit = Math.min(exit, slabExit(y, normalY, aperture.minY, aperture.maxY));
        exit = Math.min(exit, slabExit(z, normalZ, aperture.minZ, aperture.maxZ));
        double travel = Math.max(0.0D, exit) + clearance;
        return new Vec3(x + normalX * travel, y + normalY * travel, z + normalZ * travel);
    }

    private static double slabExit(double origin, double direction, double min, double max) {
        if (direction > 0.0D) {
            return (max - origin) / direction;
        }
        if (direction < 0.0D) {
            return (min - origin) / direction;
        }
        return Double.POSITIVE_INFINITY;
    }

    /**
     * {@code eye} looking against the unit {@code normal} (pointing to the side the eye is on) into {@code aperture}, or null
     * when the eye sits inside the aperture's box or behind it. The projection is {@code root}'s with an off-axis window
     * around the box, so its near plane and depth convention are the ones coverage clips with.
     */
    static Facing facing(CameraRenderState root, Vec3 eye, AABB aperture, Vec3 normal) {
        return window(root, eye, aperture, normal, false);
    }

    /**
     * Like {@link #facing}, but with the window seen from the aperture plane itself: everything past the aperture that an
     * eye coming out of it sees from anywhere between the plane and {@code eye}. The first frame after a swap can draw from
     * any point that close to the plane.
     */
    static Facing crossing(CameraRenderState root, Vec3 eye, AABB aperture, Vec3 normal) {
        return window(root, eye, aperture, normal, true);
    }

    private static Facing window(CameraRenderState root, Vec3 eye, AABB aperture, Vec3 normal, boolean fromPlane) {
        if (aperture.contains(eye)) {
            return null;
        }
        Vec3 center = aperture.getCenter();
        if ((eye.x - center.x) * normal.x + (eye.y - center.y) * normal.y + (eye.z - center.z) * normal.z <= 0.0D) {
            return null;
        }
        Vector3f forward = new Vector3f((float) -normal.x, (float) -normal.y, (float) -normal.z);
        Vector3f up = Math.abs(forward.y) > 0.999F ? new Vector3f(0.0F, 0.0F, 1.0F) : new Vector3f(0.0F, 1.0F, 0.0F);
        Matrix4f view = new Matrix4f().setLookAlong(forward, up);
        float left = Float.POSITIVE_INFINITY;
        float right = Float.NEGATIVE_INFINITY;
        float bottom = Float.POSITIVE_INFINITY;
        float top = Float.NEGATIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            Vector3f point = view.transformDirection(new Vector3f(
                (float) (((corner & 1) == 0 ? aperture.minX : aperture.maxX) - eye.x),
                (float) (((corner & 2) == 0 ? aperture.minY : aperture.maxY) - eye.y),
                (float) (((corner & 4) == 0 ? aperture.minZ : aperture.maxZ) - eye.z)));
            float depth = fromPlane ? NEAREST_CORNER : Math.max(NEAREST_CORNER, -point.z);
            left = Math.min(left, point.x / depth);
            right = Math.max(right, point.x / depth);
            bottom = Math.min(bottom, point.y / depth);
            top = Math.max(top, point.y / depth);
        }
        Matrix4f projection = new Matrix4f(root.projectionMatrix)
            .m00(2.0F / (right - left)).m20((right + left) / (right - left))
            .m11(2.0F / (top - bottom)).m21((top + bottom) / (top - bottom));
        return camera(root, eye, view, projection);
    }

    /**
     * {@code root}'s view turned through {@code transform} and moved to {@code eye}: the camera the first frame after a
     * crossing draws from, with the same projection.
     */
    static Facing carried(CameraRenderState root, Vec3 eye, OpticTransform transform) {
        Matrix4f toWorld = new Matrix4f(root.viewRotationMatrix).invert();
        Vector3f forward = toWorld.transformDirection(new Vector3f(0.0F, 0.0F, -1.0F));
        Vector3f up = toWorld.transformDirection(new Vector3f(0.0F, 1.0F, 0.0F));
        Vec3d carriedForward = transform.vector(new Vec3d(forward.x, forward.y, forward.z));
        Vec3d carriedUp = transform.vector(new Vec3d(up.x, up.y, up.z));
        Matrix4f view = new Matrix4f().setLookAlong((float) carriedForward.x(), (float) carriedForward.y(), (float) carriedForward.z(),
            (float) carriedUp.x(), (float) carriedUp.y(), (float) carriedUp.z());
        return camera(root, eye, view, new Matrix4f(root.projectionMatrix));
    }

    private static Facing camera(CameraRenderState root, Vec3 eye, Matrix4f view, Matrix4f projection) {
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
