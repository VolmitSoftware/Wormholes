package art.arcane.wormholes.modded.client.render;

import org.joml.Matrix4f;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import art.arcane.optics.frame.OpticTransform;
import art.arcane.optics.frame.Similarity;
import art.arcane.optics.transform.Affine;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.ClientRenderAccess;

final class PortalProjection {
    private static final Vec3d ORIGIN = new Vec3d(0.0D, 0.0D, 0.0D);
    private static final Vec3d UNIT_X = new Vec3d(1.0D, 0.0D, 0.0D);
    private static final Vec3d UNIT_Y = new Vec3d(0.0D, 1.0D, 0.0D);
    private static final Vec3d UNIT_Z = new Vec3d(0.0D, 0.0D, 1.0D);
    private PortalProjection() {
    }

    static Matrix4f rotation(OpticTransform transform) {
        return new Matrix4f().m00(transform.permutation().x().x()).m01(transform.permutation().x().y()).m02(transform.permutation().x().z())
            .m10(transform.permutation().y().x()).m11(transform.permutation().y().y()).m12(transform.permutation().y().z())
            .m20(transform.permutation().z().x()).m21(transform.permutation().z().y()).m22(transform.permutation().z().z());
    }

    static Matrix4d destinationToSource(OpticTransform transform) {
        return new Matrix4d().m00(transform.permutation().x().x()).m01(transform.permutation().x().y()).m02(transform.permutation().x().z())
            .m10(transform.permutation().y().x()).m11(transform.permutation().y().y()).m12(transform.permutation().y().z())
            .m20(transform.permutation().z().x()).m21(transform.permutation().z().y()).m22(transform.permutation().z().z())
            .m30(transform.translationX()).m31(transform.translationY()).m32(transform.translationZ());
    }

    static Matrix4d matrix(Affine affine) {
        return new Matrix4d().m00(affine.element(0, 0)).m01(affine.element(1, 0)).m02(affine.element(2, 0))
            .m10(affine.element(0, 1)).m11(affine.element(1, 1)).m12(affine.element(2, 1))
            .m20(affine.element(0, 2)).m21(affine.element(1, 2)).m22(affine.element(2, 2))
            .m30(affine.element(0, 3)).m31(affine.element(1, 3)).m32(affine.element(2, 3));
    }

    static Matrix4d matrix(Similarity similarity) {
        Vec3d origin = similarity.point(ORIGIN);
        Vec3d x = similarity.vector(UNIT_X);
        Vec3d y = similarity.vector(UNIT_Y);
        Vec3d z = similarity.vector(UNIT_Z);
        return new Matrix4d().m00(x.x()).m01(x.y()).m02(x.z())
            .m10(y.x()).m11(y.y()).m12(y.z())
            .m20(z.x()).m21(z.y()).m22(z.z())
            .m30(origin.x()).m31(origin.y()).m32(origin.z());
    }

    /** Subtract in world precision before converting to the GPU matrix, just as terrain does. */
    static Matrix4f apertureView(Matrix4fc rotation, Vec3 eye, Matrix4dc meshToSource) {
        return new Matrix4f(meshToSource).setTranslation((float) (meshToSource.m30() - eye.x),
            (float) (meshToSource.m31() - eye.y), (float) (meshToSource.m32() - eye.z)).mulLocal(rotation);
    }

    static Vector4f clipDistance(Matrix4fc projection, Matrix4fc viewRotation, Vector4fc cameraPlane) {
        return new Matrix4f(projection).mul(viewRotation).invert().transpose()
            .transform(new Vector4f(cameraPlane)).negate();
    }

    static Matrix4f clip(Matrix4fc projection, Matrix4fc viewRotation, Vector4fc cameraPlane, boolean zeroToOne) {
        Vector4f plane = new Matrix4f(viewRotation).invert().transpose().transform(new Vector4f(cameraPlane));
        float lowClip = zeroToOne ? 0.0f : -1.0f;
        boolean reversed = ClientRenderAccess.reversedDepth();
        float nearClip = reversed ? 1.0f : lowClip;
        float farClip = reversed ? lowClip : 1.0f;
        Vector4f corner = new Matrix4f(projection).invert().transform(new Vector4f(
            plane.x > 0 ? -1 : 1, plane.y > 0 ? -1 : 1, farClip, 1));
        float denominator = plane.dot(corner);
        if (!Float.isFinite(denominator) || denominator >= -0.000001f) {
            return new Matrix4f(projection);
        }
        plane.mul((farClip - nearClip) / denominator);
        return new Matrix4f(projection).m02(nearClip * projection.m03() + plane.x).m12(nearClip * projection.m13() + plane.y)
            .m22(nearClip * projection.m23() + plane.z).m32(nearClip * projection.m33() + plane.w);
    }
}
