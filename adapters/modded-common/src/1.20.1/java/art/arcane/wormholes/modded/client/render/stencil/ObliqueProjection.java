package art.arcane.wormholes.modded.client.render.stencil;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;

/** Cuts at the plane of an opening with the near plane of the projection, for shaders that cannot write a clip distance. */
final class ObliqueProjection {
    private static final double MIN_REACH = 1.0E-12D;

    private ObliqueProjection() {
    }

    /**
     * {@code projection} with {@code viewPlane} in place of its near plane, after E. Lengyel, "Oblique View Frustum Depth
     * Projection and Clipping". Unchanged when the camera stands on the side the plane keeps.
     */
    static Matrix4f of(Matrix4fc projection, Vector4fc viewPlane) {
        Matrix4f oblique = new Matrix4f(projection);
        if (viewPlane.w() >= 0.0F) {
            return oblique;
        }
        Vector4f clipPlane = ViewTransforms.toClip(viewPlane, projection);
        Vector4f farCorner = new Vector4f(Math.signum(clipPlane.x), Math.signum(clipPlane.y), 1.0F, 1.0F)
            .mul(new Matrix4f(projection).invert());
        float reach = farCorner.dot(viewPlane);
        if (Math.abs(reach) < MIN_REACH) {
            return oblique;
        }
        // The far plane is the fourth row minus the third. This scale keeps it on the corner, so the depth range stays usable.
        Vector4f near = new Vector4f(viewPlane).mul(2.0F / reach)
            .sub(projection.m03(), projection.m13(), projection.m23(), projection.m33());
        return oblique.m02(near.x).m12(near.y).m22(near.z).m32(near.w);
    }
}
