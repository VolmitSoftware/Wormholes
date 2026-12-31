package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.PortalGpuMesh;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4d;
import org.joml.Matrix4f;

import java.util.List;

/**
 * Draws the views in the middle of the render of their level. The stencil of a pixel is the number of openings it is seen
 * through.
 */
final class InlineViewPass {
    private final ViewFrame frame;
    private final DestinationRenderer destination;
    private int drawnViews;

    InlineViewPass(ViewFrame frame, DestinationRenderer destination) {
        this.frame = frame;
        this.destination = destination;
    }

    void reset() {
        drawnViews = 0;
    }

    /** Views drawn in this frame, at every depth. */
    int drawnViews() {
        return drawnViews;
    }

    /** Draws the views of the current level. False when nothing was drawn. */
    boolean draw(FrameCamera camera) {
        Minecraft minecraft = Minecraft.getInstance();
        ViewNesting nesting = frame.nesting();
        List<PortalView> visible = frame.select(minecraft.level, PortalViewRenderer.instance().selectionCamera(camera));
        if (visible.isEmpty()) {
            return drawMeshes(camera);
        }
        int before = drawnViews;
        destination.flush();
        ClientRenderAccess.mainTarget(minecraft).bindWrite(false);
        try {
            if (nesting.claimStencilClear()) {
                ApertureStencil.clear();
            }
            for (PortalView view : visible) {
                if (!frame.canEnter(view)) {
                    continue;
                }
                if (!PortalBackends.pipeline().prepareView(view)) {
                    frame.skip();
                    continue;
                }
                if (!nesting.claimView()) {
                    continue;
                }
                try {
                    drawView(view, camera);
                } catch (RuntimeException failure) {
                    frame.failed(view, failure);
                }
            }
            return drawMeshes(camera) || drawnViews != before;
        } finally {
            ApertureStencil.leave(nesting.depth());
        }
    }

    private void drawView(PortalView view, FrameCamera camera) {
        PortalGpuMesh mesh = view.mesh(WormholesClient.instance().config().portalShapeSubdivisions);
        if (mesh == null) {
            return;
        }
        // Floats lose the position of an opening far from the origin, but not its distance from the camera.
        Matrix4d relative = new Matrix4d().translation(-camera.pos().x, -camera.pos().y, -camera.pos().z).mul(view.surface().model());
        Matrix4f aperture = new Matrix4f(camera.viewRotation()).mul(new Matrix4f(relative));
        int outer = frame.nesting().depth();
        boolean closed = false;
        try {
            ApertureStencil.open(outer);
            StencilPipelines.mask(mesh, aperture);
            drawDestination(view, camera);
            // The mesh covers the raised pixels exactly, so writing its depth also lowers them. What the outer level draws
            // later is then tested against the opening, not against the level behind it.
            ApertureStencil.close(outer);
            StencilPipelines.depth(mesh, aperture);
            closed = true;
        } finally {
            if (!closed) {
                ApertureStencil.close(outer);
                StencilPipelines.clamp();
            }
        }
        drawnViews++;
    }

    private void drawDestination(PortalView view, FrameCamera camera) {
        ViewNesting nesting = frame.nesting();
        PortalViewSelection.Camera through = PortalViewSelection.through(PortalViewRenderer.instance().selectionCamera(camera), view);
        boolean outerMirrored = nesting.mirrored();
        int inner = nesting.enter(ViewTransforms.reflects(view.toDestination()));
        frame.push(view, through);
        try {
            destination.render(view, camera, frame.projection(), inner, nesting.mirrored(), outerMirrored);
        } finally {
            frame.pop();
            nesting.exit();
        }
    }

    private boolean drawMeshes(FrameCamera camera) {
        if (!frame.nestedMeshes()) {
            return false;
        }
        ClientPortalRenderer.instance().renderNested(frame.parentStreamKey(), frame.home(), camera, frame.projection(), frame.nesting().depth(),
            frame.recursionCeiling());
        return true;
    }
}
