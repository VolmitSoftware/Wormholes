package art.arcane.wormholes.modded.client.render;

import art.arcane.wormholes.modded.client.ClientPortalInteraction;
import art.arcane.wormholes.modded.client.WormholesClient;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;

/** A change in orientation around a fixed eye preserves the rays inside the captured frustum. */
public final class PortalReprojection<T> {
    private static final long TICK_NANOS = 50_000_000L;
    private static final long ANIMATION_NANOS = 16_666_667L;
    private final LongSupplier clock;
    private ClientPortalInteraction.HighlightKey highlight;
    private final Matrix4f rotation = new Matrix4f();
    private final Matrix4f lens = new Matrix4f();
    private List<T> openings = List.of();
    private Vec3 eye;
    private long tick;
    private long captured;
    private long maxAge;
    private boolean complete;

    public PortalReprojection() {
        this(System::nanoTime);
    }

    PortalReprojection(LongSupplier clock) {
        this.clock = clock;
    }

    private static ClientPortalInteraction.HighlightKey currentHighlight() {
        WormholesClient client = WormholesClient.instance();
        return client == null ? null : client.seamlessTravel().interaction().highlightKey();
    }

    public void forget() {
        highlight = null;
        openings = List.of();
        eye = null;
    }

    public void remember(CameraRenderState camera, Matrix4fc projection, List<T> views, long time, boolean fullyVisible, boolean animated) {
        eye = camera.pos;
        rotation.set(camera.viewRotationMatrix);
        lens.set(projection);
        openings = List.copyOf(views);
        tick = time;
        complete = fullyVisible;
        maxAge = animated ? ANIMATION_NANOS : TICK_NANOS;
        highlight = currentHighlight();
        captured = clock.getAsLong();
    }

    public boolean matches(CameraRenderState camera, Matrix4fc projection, List<T> views, long time) {
        return matches(camera, projection, views, time, 0, 0, 0, 0);
    }

    /** Bounds enclose all of the current opening in normalized device coordinates. */
    public boolean matches(CameraRenderState camera, Matrix4fc projection, List<T> views, long time,
                           double left, double bottom, double right, double top) {
        return eye != null && tick == time && clock.getAsLong() - captured < maxAge
            && eye.equals(camera.pos) && openings.equals(views) && Objects.equals(highlight, currentHighlight())
            && (!needsCoverage(camera, projection)
                || covers(rotation, lens, camera, projection, left, bottom, right, top));
    }

    public boolean needsCoverage(CameraRenderState camera, Matrix4fc projection) {
        return !complete && !sameFrustum(camera, projection);
    }

    /** At a fixed eye the mapping between perspective images is independent of depth. Each
     * captured clip plane is a linear inequality, so checking the four extremes suffices. */
    public static boolean covers(Matrix4fc rotation, Matrix4fc lens, CameraRenderState camera, Matrix4fc projection,
                                 double left, double bottom, double right, double top) {
        if (!(left >= -1 && left < right && right <= 1 && bottom >= -1 && bottom < top && top <= 1)
            || !pinhole(rotation, lens) || !pinhole(camera.viewRotationMatrix, projection)) {
            return false;
        }
        Matrix3d rays = image(rotation, lens).mul(image(camera.viewRotationMatrix, projection).invert());
        return inside(rays, left, bottom) && inside(rays, right, bottom)
            && inside(rays, left, top) && inside(rays, right, top);
    }

    private static boolean pinhole(Matrix4fc view, Matrix4fc projection) {
        return view.isAffine() && view.m30() == 0 && view.m31() == 0 && view.m32() == 0
            && projection.m30() == 0 && projection.m31() == 0 && projection.m33() == 0
            && projection.m23() != 0 && projection.m00() != 0 && projection.m11() != 0;
    }

    // Camera-relative direction to clip (x, y, w), independent of depth convention.
    private static Matrix3d image(Matrix4fc view, Matrix4fc lens) {
        return new Matrix3d(lens.m00(), lens.m01(), lens.m03(), lens.m10(), lens.m11(), lens.m13(),
            lens.m20(), lens.m21(), lens.m23()).mul(new Matrix3d(view));
    }

    private static boolean inside(Matrix3d rays, double x, double y) {
        double w = rays.m02() * x + rays.m12() * y + rays.m22();
        double u = rays.m00() * x + rays.m10() * y + rays.m20();
        double v = rays.m01() * x + rays.m11() * y + rays.m21();
        return Math.max(Math.abs(u), Math.abs(v)) < w * (1 - 1.0e-5);
    }

    /** Even a subpixel lens jitter needs reprojection, although it can safely reuse the image. */
    public boolean pixelAligned(CameraRenderState camera, Matrix4fc projection) {
        return camera.pos.equals(eye) && rotation.equals(camera.viewRotationMatrix) && lens.equals(projection);
    }

    private boolean sameFrustum(CameraRenderState camera, Matrix4fc projection) {
        // TAA shifts the optical center by subpixel offsets, even at rest. The sampler clamps
        // those edge samples. A real turn or zoom can expose rays outside a clipped capture.
        return rotation.equals(camera.viewRotationMatrix) && lens.m00() == projection.m00() && lens.m11() == projection.m11()
            && lens.equals(projection, 0.003f);
    }

    public Matrix4fc lens() {
        return lens;
    }

    public Matrix4fc rotation() {
        return rotation;
    }
}
