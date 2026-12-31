package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.AperturePolygon;
import art.arcane.optics.frame.AxisPermutation;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Face;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector4d;
import org.joml.Vector4dc;
import org.joml.Vector4f;
import org.joml.Vector4fc;

/** Maps the camera and the plane of an opening into the level behind it. Planes keep the side where {@code ax + by + cz + d >= 0}. */
public final class ViewTransforms {
    private ViewTransforms() {
    }

    public static Vec3d destinationEye(Similarity toDestination, Vec3d eye) {
        return toDestination.point(eye);
    }

    /** The view matrix that shows a point of the destination where {@code view} shows the point it was mapped from. */
    public static Matrix4f destinationView(Matrix4fc view, Similarity toDestination) {
        return new Matrix4f(view)
            .mul(rotation(toDestination.rigid().permutation()).transpose())
            .scale((float) (1.0D / toDestination.scale()));
    }

    public static boolean reflects(Similarity toDestination) {
        return toDestination.rigid().reflects();
    }

    /** The rotation that turns a sprite towards the screen. A mirrored view has none, so its left and right are swapped first. */
    public static Quaternionf billboards(Matrix4fc view) {
        Matrix3f facing = new Matrix3f(view);
        if (facing.determinant() < 0.0F) {
            facing.scaleLocal(-1.0F, 1.0F, 1.0F);
        }
        return facing.getUnnormalizedRotation(new Quaternionf()).conjugate().normalize();
    }

    /**
     * The plane of an opening in the destination level, keeping what lies behind the opening. Blocks flush with the opening
     * are cut when {@code margin} is above zero.
     */
    public static Vector4d exitPlane(PortalSurface surface, Similarity toDestination, double margin) {
        Vec3d kept = toDestination.vector(surface.servedNormal()).multiply(-1.0D / toDestination.scale());
        return new Vector4d(kept.x(), kept.y(), kept.z(), -kept.dot(toDestination.point(surface.planePoint())) - margin);
    }

    public static Vector4f toView(Vector4dc worldPlane, Vec3d camera, Matrix4fc view) {
        double constant = worldPlane.w() + worldPlane.x() * camera.x() + worldPlane.y() * camera.y() + worldPlane.z() * camera.z();
        return new Vector4f((float) worldPlane.x(), (float) worldPlane.y(), (float) worldPlane.z(), (float) constant)
            .mulTranspose(new Matrix4f(view).invert());
    }

    public static Vector4f toClip(Vector4fc viewPlane, Matrix4fc projection) {
        return new Vector4f(viewPlane).mulTranspose(new Matrix4f(projection).invert());
    }

    /** Whether a box lies completely on the side the plane cuts away. */
    static boolean outside(AABB bounds, Vector4dc plane) {
        double x = plane.x() >= 0.0D ? bounds.maxX : bounds.minX;
        double y = plane.y() >= 0.0D ? bounds.maxY : bounds.minY;
        double z = plane.z() >= 0.0D ? bounds.maxZ : bounds.minZ;
        return plane.x() * x + plane.y() * y + plane.z() * z + plane.w() < 0.0D;
    }

    public static Matrix4f cullingProjection(Matrix4fc projection, boolean zeroToOne) {
        if (!ClientRenderAccess.reversedDepth()) {
            return new Matrix4f(projection);
        }
        return new Matrix4f(projection)
            .m02((zeroToOne ? projection.m03() : 0.0F) - projection.m02())
            .m12((zeroToOne ? projection.m13() : 0.0F) - projection.m12())
            .m22((zeroToOne ? projection.m23() : 0.0F) - projection.m22())
            .m32((zeroToOne ? projection.m33() : 0.0F) - projection.m32());
    }

    public static AperturePolygon.ClipDepth coverageDepth(double[] matrix, boolean zeroToOne) {
        if (ClientRenderAccess.reversedDepth()) {
            return zeroToOne ? AperturePolygon.ClipDepth.ZERO_TO_ONE : AperturePolygon.ClipDepth.NEGATIVE_ONE_TO_ONE;
        }
        matrix[2] = matrix[3];
        matrix[6] = matrix[7];
        matrix[10] = matrix[11];
        matrix[14] = matrix[15];
        return AperturePolygon.ClipDepth.ZERO_TO_ONE;
    }

    public static Matrix4f rotation(AxisPermutation permutation) {
        Face x = permutation.x();
        Face y = permutation.y();
        Face z = permutation.z();
        return new Matrix4f().m00(x.x()).m01(x.y()).m02(x.z())
            .m10(y.x()).m11(y.y()).m12(y.z())
            .m20(z.x()).m21(z.y()).m22(z.z());
    }
}
