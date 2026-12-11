package art.arcane.wormholes.modded.client.render;

import art.arcane.optics.render.table.ProjectionAffine;
import art.arcane.optics.render.table.ProjectionMatrix;
import art.arcane.optics.render.table.ProjectionRow;
import org.joml.Matrix3d;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector4f;

/** Builds projection table rows from a streamed projection's per-frame plan. */
final class StreamedProjectionRows {
    private StreamedProjectionRows() {
    }

    /**
     * One streamed projection's row. The content (mesh) space is the destination world as the terrain draws it, so the
     * frame maps {@code content - contentEye} to {@code root - rootEye}.
     *
     * @param viewClip     the aperture plane relative to the content camera, as the terrain shader cuts with it
     * @param apertureClip the parent aperture's plane in this projection's aperture mesh space, zero for a root
     * @param depthToRoot  the map from this projection's clipped clip space to the root's clip space
     */
    static ProjectionRow row(int parentRow, int depth, int projectionId, int lightmapSlot, Matrix4d contentToRoot, Vector3d rootEye,
                             Vector3d contentEye, Vector4f viewClip, Vector4f apertureClip, PortalViewport viewport, boolean zeroToOne,
                             Matrix4f depthToRoot, ProjectionRow.Shade shade, ProjectionRow.Fog fog, ProjectionRow.Feather feather) {
        Vector3d translation = contentToRoot.transformPosition(new Vector3d(contentEye)).sub(rootEye);
        ProjectionAffine frame = ProjectionAffine.of(
            contentToRoot.m00(), contentToRoot.m10(), contentToRoot.m20(), translation.x,
            contentToRoot.m01(), contentToRoot.m11(), contentToRoot.m21(), translation.y,
            contentToRoot.m02(), contentToRoot.m12(), contentToRoot.m22(), translation.z);
        Matrix3d normalToRoot = contentToRoot.get3x3(new Matrix3d()).invert().transpose();
        Vector3d normal = normalToRoot.transform(new Vector3d(viewClip.x, viewClip.y, viewClip.z));
        double offset = viewClip.w - normal.dot(translation);
        ProjectionRow.Vector clip = new ProjectionRow.Vector((float) normal.x, (float) normal.y, (float) normal.z, (float) offset);
        ProjectionRow.DepthTransform depthTransform = new ProjectionRow.DepthTransform(zeroToOne ? 1.0f : 0.5f, zeroToOne ? 0.0f : 0.5f,
            ProjectionMatrix.of(depthToRoot.get(new float[ProjectionMatrix.FLOATS])));
        return new ProjectionRow(parentRow, depth, projectionId, lightmapSlot, frame,
            ProjectionRow.Eye.of(contentEye.x, contentEye.y, contentEye.z), clip,
            new ProjectionRow.Viewport(viewport.x(), viewport.y(), viewport.width(), viewport.height()), depthTransform, shade, fog,
            ProjectionRow.Sky.NONE, feather, vector(viewClip), vector(apertureClip));
    }

    static ProjectionRow.Shade shade(int mode, float determinant, int skyKind, Matrix4fc transform) {
        return new ProjectionRow.Shade(mode, determinant, skyKind, ProjectionAffine.of(
            transform.m00(), transform.m10(), transform.m20(), transform.m30(),
            transform.m01(), transform.m11(), transform.m21(), transform.m31(),
            transform.m02(), transform.m12(), transform.m22(), transform.m32()));
    }

    static ProjectionRow.Vector vector(Vector4f value) {
        return new ProjectionRow.Vector(value.x, value.y, value.z, value.w);
    }
}
