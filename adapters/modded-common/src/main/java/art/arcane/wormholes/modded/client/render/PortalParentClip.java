package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.aperture.AperturePolygon;
import art.arcane.optics.math.Vec3d;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Vector4d;
import org.joml.Vector4f;

/** The composite shader discards positive distances in the child's mesh coordinates. */
final class PortalParentClip {
    private final AperturePolygon.Plane plane;
    private final boolean front;
    private final Matrix4d parentSpace;
    private final Matrix4d childSpace;
    private final AperturePolygon aperture;
    private final AffinePortalSurface affine;
    private final Vector4f uniform;
    private final boolean hidden;

    private PortalParentClip(AperturePolygon.Plane plane, boolean front, Matrix4dc parentSpace, Matrix4dc childSpace,
                             ApertureDescriptor geometry, AperturePolygon aperture, AffinePortalSurface affine) {
        this.plane = plane;
        this.front = front;
        this.parentSpace = new Matrix4d(parentSpace);
        this.childSpace = new Matrix4d(childSpace);
        this.aperture = aperture;
        this.affine = affine;
        Matrix4d toParent = new Matrix4d(parentSpace).invert().mul(childSpace);
        if (affine != null) {
            toParent.mul(affine.meshToSource());
            geometry = affine.localGeometry();
        }
        Vector4d result = new Vector4d(plane.x(), plane.y(), plane.z(), plane.offset()).mulTranspose(toParent);
        double offset = result.w + result.x * geometry.originX() + result.y * geometry.originY() + result.z * geometry.originZ();
        float side = front ? 1 : -1;
        uniform = new Vector4f(side * (float) result.x, side * (float) result.y, side * (float) result.z, side * (float) offset);
        // Two opposite corners enclose every mask and tessellation in the local axis-aligned mesh.
        Vec3d a = aperture.point(0, 0);
        Vec3d b = aperture.point(geometry.apertureWidth(), geometry.apertureHeight());
        double x = uniform.x * (float) ((uniform.x < 0 ? Math.max(a.x(), b.x()) : Math.min(a.x(), b.x())) - geometry.originX());
        double y = uniform.y * (float) ((uniform.y < 0 ? Math.max(a.y(), b.y()) : Math.min(a.y(), b.y())) - geometry.originY());
        double z = uniform.z * (float) ((uniform.z < 0 ? Math.max(a.z(), b.z()) : Math.min(a.z(), b.z())) - geometry.originZ());
        // Keep coplanar views and near-cancellation in the shader, including at the world border.
        double error = 1e-5 * (1 + Math.abs(x) + Math.abs(y) + Math.abs(z) + Math.abs(uniform.w));
        hidden = x + y + z + uniform.w > error;
    }

    static PortalParentClip resolve(PortalParentClip previous, AperturePolygon.Plane plane, boolean front,
                                    Matrix4dc parentSpace, Matrix4dc childSpace, ApertureDescriptor geometry,
                                    AperturePolygon aperture, AffinePortalSurface affine) {
        if (previous != null && previous.plane == plane && previous.front == front && previous.aperture == aperture
            && previous.affine == affine && previous.parentSpace.equals(parentSpace) && previous.childSpace.equals(childSpace)) {
            return previous;
        }
        return new PortalParentClip(plane, front, parentSpace, childSpace, geometry, aperture, affine);
    }

    Vector4f uniform() { return uniform; }
    boolean hidden() { return hidden; }
}
