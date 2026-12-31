package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.PortalGpuMesh;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4d;
import org.joml.Matrix4f;

/** The mesh of an opening and the matrix that places it in front of the camera; a shaped mesh uses other pipelines than a plain one. */
record Aperture(PortalGpuMesh mesh, boolean shaped, Matrix4f view) {
    /** The opening of {@code view} as {@code camera} sees it, or null when it has no mesh. */
    static Aperture of(PortalView view, CameraRenderState camera) {
        PortalGpuMesh mesh = view.mesh(WormholesClient.instance().config().portalShapeSubdivisions);
        if (mesh == null) {
            return null;
        }
        // Floats lose the position of an opening far from the origin, but not its distance from the camera.
        Matrix4d relative = new Matrix4d().translation(-camera.pos.x, -camera.pos.y, -camera.pos.z).mul(view.surface().model());
        return new Aperture(mesh, view.shaped(), new Matrix4f(camera.viewRotationMatrix).mul(new Matrix4f(relative)));
    }
}
