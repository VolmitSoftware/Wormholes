package art.arcane.wormholes.modded;

import art.arcane.optics.frame.Frame;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.transform.Affine;
import art.arcane.optics.transform.Quaternion;

import java.util.Map;

/** The block aperture remains the template. Only a released placement goes into the portal document. */
final class PortalPlacement {
    private static final String KEY = "placement";
    private static final double DRAG_MARGIN = 4;
    // Near a 45-degree seam, require roughly two degrees of further rotation to switch the terrain grid.
    private static final double AXIS_HYSTERESIS = .05;
    private Vec3d meshCenter;
    private double meshPadding;
    private Affine templateToSource;
    private PortalPose base;
    private PortalPose saved;
    private Frame meshFrame;
    private PortalPose current;
    private PortalPose previous;
    private Runnable onChange;
    private long tick = Long.MIN_VALUE;

    PortalPlacement(Map<String, Object> values) {
        if (values.remove(KEY) instanceof Map<?, ?> data) {
            try {
                set(new PortalPose(new Vec3d(number(data, "x"), number(data, "y"), number(data, "z")),
                    new Quaternion(number(data, "qx"), number(data, "qy"), number(data, "qz"), number(data, "qw")),
                    number(data, "width"), number(data, "height")));
            } catch (IllegalArgumentException ignored) {
                // A malformed placement must not prevent the original aperture from loading.
            }
        }
    }

    private static double number(Map<?, ?> data, String key) {
        if (data.get(key) instanceof Number number && Double.isFinite(number.doubleValue())) {
            return number.doubleValue();
        }
        throw new IllegalArgumentException(key);
    }

    void write(Map<String, Object> document) {
        if (saved != null) {
            Vec3d center = saved.center();
            Quaternion rotation = saved.rotation();
            document.put(KEY, Map.of("x", center.x(), "y", center.y(), "z", center.z(),
                "qx", rotation.x(), "qy", rotation.y(), "qz", rotation.z(), "qw", rotation.w(),
                "width", saved.width(), "height", saved.height()));
        }
    }

    void reframe(Vec3d center, Frame frame, Box area) {
        templateToSource = null;
        base = PortalPose.of(center, frame, span(area, frame.getRight().axisIndex()), span(area, frame.getUp().axisIndex()));
    }

    private static double span(Box area, int axis) {
        return area == null ? 1 : Math.floor(area.max(axis)) - Math.floor(area.min(axis)) + 1;
    }

    PortalPose base() {
        return base;
    }

    boolean moved() {
        return current != null;
    }

    PortalPose pose() {
        return current == null ? base : current;
    }

    /** Wiring only moves on release. */
    Vec3d anchor() {
        return (saved == null ? base : saved).center();
    }

    PortalPose previous() {
        return previous == null ? pose() : previous;
    }

    long tick() {
        return tick;
    }

    void onChange(Runnable listener) {
        onChange = listener;
    }

    // The block stream has a cardinal frame. Aim its half-space at the placed exit,
    // leaving the exact rotation for the renderer and travel transform.
    Frame meshFrame() {
        return meshFrame;
    }

    Vec3d meshOrigin(boolean front) {
        if (meshPadding == 0) {
            return meshCenter;
        }
        // The stream covers one side of a cardinal plane. Start behind the entire
        // tilted aperture so the renderer, not the section boundary, clips the image.
        return meshCenter.add(meshFrame.getNormal().toVector().multiply(front ? meshPadding : -meshPadding));
    }

    Vec3d placedPoint(Vec3d point) {
        if (current == null) {
            return point;
        }
        if (templateToSource == null) {
            templateToSource = current.affine().compose(base.affine().inverse());
        }
        return templateToSource.point(point);
    }

    static Frame nearestFrame(Vec3d normal, Quaternion rotation) {
        Face face = Face.closest(normal);
        Vec3d top = rotation.rotate(Vec3d.UNIT_Y);
        Vec3d axis = face.toVector();
        Vec3d tangent = top.subtract(axis.multiply(top.dot(axis)));
        return tangent.lengthSquared() < 1e-12 ? Frame.canonical(face) : Frame.fromNormalUp(face, Face.closest(tangent));
    }

    private void updateMesh() {
        if (current == null) {
            meshCenter = null;
            meshFrame = null;
            return;
        }
        boolean dragging = current != saved;
        // Reuse the same sections across small wand adjustments, even near a block edge.
        if (!dragging || meshCenter == null || current.center().distance(meshCenter) > DRAG_MARGIN) {
            meshCenter = current.center();
        }
        Vec3d normal = current.normal();
        // Changing the grid discards the remote terrain. Its roll does not affect coverage,
        // and either grid works at a seam. The aperture always uses the exact pose.
        boolean retain = dragging && meshFrame != null
            && Face.closest(normal).toVector().dot(normal) - meshFrame.getNormal().toVector().dot(normal) <= AXIS_HYSTERESIS;
        if (!retain) {
            meshFrame = nearestFrame(normal, current.rotation());
        }
        Vec3d axis = meshFrame.getNormal().toVector();
        double span = Math.abs(current.right().dot(axis)) * current.width()
            + Math.abs(current.up().dot(axis)) * current.height();
        double required = (dragging ? DRAG_MARGIN : 0) + Math.ceil(Math.max(0, span * 0.5 - 1e-8));
        // A corner straddling a whole-block boundary must not toggle between two stream origins.
        if (!retain || meshPadding < required || meshPadding > required + DRAG_MARGIN) {
            meshPadding = required;
        }
    }

    private void apply(PortalPose pose) {
        current = pose;
        templateToSource = null;
        updateMesh();
        if (onChange != null) {
            onChange.run();
        }
    }

    void set(PortalPose pose) {
        saved = pose;
        previous = null;
        tick = Long.MIN_VALUE;
        apply(pose);
    }

    void preview(PortalPose pose, long gameTime) {
        if (pose.equals(pose())) {
            return;
        }
        if (tick != gameTime) {
            previous = pose();
            tick = gameTime;
        }
        apply(pose);
    }

    boolean commit() {
        boolean changed = current != saved;
        saved = current;
        updateMesh();
        return changed;
    }

    void cancel() {
        set(saved);
    }
}
