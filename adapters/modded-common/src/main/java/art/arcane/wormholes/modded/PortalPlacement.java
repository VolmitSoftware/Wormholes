package art.arcane.wormholes.modded;

import art.arcane.optics.frame.Frame;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.transform.Quaternion;

import java.util.Map;

/** The block aperture remains the template. Only a released placement goes into the portal document. */
final class PortalPlacement {
    private static final String KEY = "placement";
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

    /** Wiring and the mesh cache anchor move once, on release. */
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

    static Frame nearestFrame(Vec3d normal, Quaternion rotation) {
        Face face = Face.closest(normal);
        Vec3d top = rotation.rotate(Vec3d.UNIT_Y);
        Vec3d axis = face.toVector();
        Vec3d tangent = top.subtract(axis.multiply(top.dot(axis)));
        return tangent.lengthSquared() < 1e-12 ? Frame.canonical(face) : Frame.fromNormalUp(face, Face.closest(tangent));
    }

    private void apply(PortalPose pose) {
        current = pose;
        meshFrame = pose == null ? null : nearestFrame(pose.normal(), pose.rotation());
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
        return changed;
    }

    void cancel() {
        set(saved);
    }
}
