package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.AperturePolygon;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.render.ProjectionOcclusion;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

public final class PortalViewSelection {
    private static final double NEAR_CULL_BLOCKS = 0.5D;
    private static final double CLIP_MARGIN = 1.0E-5D;

    private static final ThreadLocal<Projection> CLIPPING = ThreadLocal.withInitial(Projection::new);

    private static final class Projection {
        final double[] matrix = new double[16];
        final AperturePolygon.ProjectionScratch scratch = new AperturePolygon.ProjectionScratch();
    }

    public static AperturePolygon.Bounds bounds(AperturePolygon aperture, Matrix4dc transform, boolean zeroToOne) {
        Projection projection = CLIPPING.get();
        double[] matrix = transform.get(projection.matrix);
        return aperture.projectedBounds(matrix, PortalLayerMath.coverageDepth(matrix, zeroToOne), projection.scratch);
    }

    private PortalViewSelection() {
    }

    public static Camera through(Camera camera, PortalView view) {
        Vec3d eye = PortalLayerMath.innerCamera(view.toDestination(), camera.eye());
        Matrix4f rotation = camera.view() == null ? null : PortalLayerMath.innerView(camera.view(), view.toDestination());
        // Vanilla offsets this frustum backwards until it contains the camera cube. That loop
        // cannot converge for an off-axis crop. Only crop independent section visibility tests.
        Frustum frustum = rotation == null || camera.projection() == null ? null
            : new Frustum(rotation, PortalLayerMath.cullingProjection(camera.projection(), camera.zeroToOne()));
        if (frustum != null) {
            frustum.prepare(eye.x(), eye.y(), eye.z());
        }
        return new Camera(eye, rotation, camera.projection(), frustum, coverage(view.surface(), camera), view.exit(), camera.zeroToOne());
    }

    public static List<PortalView> collect(List<PortalView> children, List<PortalView> roots, Options options, Camera camera) {
        List<PortalView> selected = new ArrayList<>();
        collect(children, roots, options, camera, selected);
        return selected;
    }

    static void collect(List<PortalView> children, List<PortalView> roots, Options options, Camera camera, List<PortalView> selected) {
        collect(children, options, camera, selected);
        collect(roots, options, camera, selected);
        if (selected.size() > 1) {
            selected.sort(Comparator.comparingDouble(view -> view.surface().distance(camera.eye())));
        }
    }

    /** Affine meshes use local column/row coordinates at z=0. Test the most distant
     * corner of each occupied rectangle against the exit plane in that space. */
    public static boolean beyondExit(AperturePolygon aperture, Matrix4dc meshToSource, Camera camera) {
        PortalSurface exit = camera.exit();
        if (exit == null) {
            return true;
        }
        Vec3d n = exit.servedNormal();
        Vector4d plane = new Vector4d(n.x(), n.y(), n.z(), -n.dot(exit.planePoint())).mulTranspose(meshToSource);
        for (AperturePolygon.Rectangle rectangle : aperture.coverageRectangles()) {
            int x = plane.x >= 0 ? rectangle.maxColumn() : rectangle.minColumn();
            int y = plane.y >= 0 ? rectangle.maxRow() : rectangle.minRow();
            if (plane.x * x + plane.y * y + plane.w > CLIP_MARGIN) {
                return true;
            }
        }
        return false;
    }

    public static boolean visible(PortalSurface surface, Camera camera) {
        Box area = surface.area();
        if (camera.exit() != null) {
            double farthest = Double.NEGATIVE_INFINITY;
            for (AperturePolygon.Rectangle rectangle : surface.aperture().coverageRectangles()) {
                for (Vec3d vertex : surface.aperture().vertices(rectangle)) {
                    farthest = Math.max(farthest, camera.exit().signedDistance(surface.placement().point(vertex)));
                }
            }
            if (farthest <= CLIP_MARGIN) {
                return false;
            }
        }
        if (camera.frustum() != null && surface.distance(camera.eye()) > NEAR_CULL_BLOCKS
            && !camera.frustum().isVisible(new AABB(area.getXa(), area.getYa(), area.getZa(),
                area.getXb(), area.getYb(), area.getZb()).inflate(0.01D))) {
            return false;
        }
        return coverage(surface, camera) != null;
    }

    public static Window coverage(PortalSurface surface, Camera camera) {
        if (camera.view() == null || camera.projection() == null) {
            return camera.window();
        }
        Matrix4d transform = new Matrix4d(camera.projection()).mul(new Matrix4d(camera.view()))
            .translate(-camera.eye().x(), -camera.eye().y(), -camera.eye().z());
        if (surface.placement() != Similarity.IDENTITY) {
            transform.mul(surface.model().translate(-surface.geometry().originX(), -surface.geometry().originY(), -surface.geometry().originZ()));
        }
        // A dimension swap can expose a frame before the new camera has a valid projection.
        if (!transform.isFinite()) {
            return null;
        }
        AperturePolygon.Bounds bounds = bounds(surface.aperture(), transform, camera.zeroToOne());
        if (bounds == null) {
            return surface.distance(camera.eye()) <= NEAR_CULL_BLOCKS ? camera.window() : null;
        }
        return new Window(bounds.minX(), bounds.minY(), bounds.maxX(), bounds.maxY()).intersect(camera.window());
    }

    public static boolean hidden(PortalView view, Vec3d eye) {
        return ProjectionOcclusion.hidden(view.source(), eye, view.surface().openingArea(), null);
    }

    private static boolean hidden(PortalView view, Camera camera, int depth) {
        // Forecast cameras without an exit have no trustworthy near plane.
        if (depth == 0) return camera.exit() == null && hidden(view, camera.eye());
        return camera.exit() != null && ProjectionOcclusion.hidden(view.source(), camera.eye(),
            view.surface().openingArea(), camera.exit());
    }

    private static void collect(List<PortalView> views, Options options, Camera camera, List<PortalView> selected) {
        for (PortalView view : views) {
            if (view.source() != options.level() || options.depth() >= Math.min(options.ceiling(), view.recursion())
                || !view.surface().servesEye(camera.eye()) || view.surface().distance(camera.eye()) > options.range()
                || !visible(view.surface(), camera)
                || hidden(view, camera, options.depth())
                || !options.available().test(view)) {
                continue;
            }
            boolean duplicate = false;
            for (PortalView candidate : selected) {
                if (candidate.surface().sameOpening(view.surface())) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                selected.add(view);
            }
        }
    }

    public record Options(ClientLevel level, int depth, int ceiling, double range, Predicate<PortalView> available) {
    }

    public record Camera(Vec3d eye, Matrix4fc view, Matrix4fc projection, Frustum frustum, Window window,
                         PortalSurface exit, boolean zeroToOne) {
    }

    public record Window(double minX, double minY, double maxX, double maxY) {
        public static final Window FULL = new Window(-1.0D, -1.0D, 1.0D, 1.0D);

        /** Crop only visibility tests. Keep the original lens for drawing and for projecting children. */
        public Matrix4f crop(Matrix4fc projection) {
            // Allow for rasterization at edges and small differences between jittered and unjittered projections.
            double left = Math.max(-1, minX - 0.01);
            double right = Math.min(1, maxX + 0.01);
            double bottom = Math.max(-1, minY - 0.01);
            double top = Math.min(1, maxY + 0.01);
            if (left == -1 && right == 1 && bottom == -1 && top == 1) {
                return new Matrix4f(projection);
            }
            float sx = (float) (2 / (right - left));
            float sy = (float) (2 / (top - bottom));
            return new Matrix4f().translation((float) (-(left + right) * sx * 0.5), (float) (-(bottom + top) * sy * 0.5), 0)
                .scale(sx, sy, 1).mul(projection);
        }

        // NDC spans two units. A margin around half the screen keeps bobbing from reallocating Iris history.
        boolean smallOpening(boolean previouslySmall) {
            double threshold = previouslySmall ? 1.1D : 0.9D;
            return maxX - minX < threshold && maxY - minY < threshold;
        }

        public Window intersect(Window other) {
            double left = Math.max(minX, other.minX);
            double bottom = Math.max(minY, other.minY);
            double right = Math.min(maxX, other.maxX);
            double top = Math.min(maxY, other.maxY);
            return left < right && bottom < top ? new Window(left, bottom, right, top) : null;
        }
    }
}
