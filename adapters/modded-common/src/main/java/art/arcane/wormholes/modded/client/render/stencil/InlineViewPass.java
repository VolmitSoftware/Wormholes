package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;

import java.util.List;

/**
 * Draws the views in the middle of the main pass of their level. The stencil of a pixel is the number of openings it is
 * seen through.
 */
final class InlineViewPass {
    private final ViewFrame frame;
    private final DestinationRenderer destination;
    private final ViewReuse reuse;

    InlineViewPass(ViewFrame frame, DestinationRenderer destination, ViewReuse reuse) {
        this.frame = frame;
        this.destination = destination;
        this.reuse = reuse;
    }

    void draw(CameraRenderState camera) {
        Minecraft minecraft = Minecraft.getInstance();
        ViewNesting nesting = frame.nesting();
        int depth = nesting.depth();
        List<PortalView> visible = frame.select(minecraft.level, PortalViewRenderer.instance().selectionCamera(camera));
        if (visible.isEmpty()) {
            if (depth == 0) {
                reuse.drop();
            }
            drawMeshes(camera);
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(minecraft);
        if (depth == 0 && reuse.begin(main, camera, visible)) {
            return;
        }
        try {
            if (nesting.claimStencilClear()) {
                ViewPasses.clearStencil(main);
            }
            for (PortalView view : visible) {
                if (!frame.canEnter(view) || !nesting.claimView()) {
                    reuse.spoil();
                    continue;
                }
                reuse.drawing(view);
                try {
                    drawView(view, camera, main);
                } catch (RuntimeException failure) {
                    reuse.spoil();
                    frame.failed(view, failure);
                }
            }
            drawMeshes(camera);
        } finally {
            ApertureStencil.leave(depth);
        }
        if (depth == 0) {
            reuse.store(destination.animated());
        }
    }

    private void drawView(PortalView view, CameraRenderState camera, RenderTarget main) {
        Aperture aperture = Aperture.of(view, camera);
        if (aperture == null) {
            return;
        }
        int outer = frame.nesting().depth();
        boolean closed = false;
        try {
            ApertureStencil.open(outer);
            ViewPasses.mask(main, aperture, false, null);
            drawDestination(view, camera, main, aperture);
            // The mesh covers the raised pixels exactly, so writing its depth also lowers them. What the outer level draws
            // later is then tested against the opening, not against the level behind it.
            ApertureStencil.close(outer);
            ViewPasses.depth(main, aperture);
            closed = true;
        } finally {
            if (!closed) {
                ApertureStencil.close(outer);
                ViewPasses.stencilOnly(main);
            }
        }
    }

    private void drawDestination(PortalView view, CameraRenderState camera, RenderTarget main, Aperture aperture) {
        ViewNesting nesting = frame.nesting();
        PortalViewSelection.Camera through = PortalViewSelection.through(PortalViewRenderer.instance().selectionCamera(camera), view);
        boolean outerMirrored = nesting.mirrored();
        int inner = nesting.enter(ViewTransforms.reflects(view.toDestination()));
        frame.push(view, through);
        try {
            ApertureStencil.inside(inner);
            destination.render(view, camera, frame.projection(), inner, nesting.mirrored(), outerMirrored);
            ApertureStencil.inside(inner);
            ViewPasses.coating(main, aperture, view.coating(), view.kind() == PortalView.Kind.MIRROR, null);
        } finally {
            frame.pop();
            nesting.exit();
        }
    }

    private void drawMeshes(CameraRenderState camera) {
        if (!frame.nestedMeshes()) {
            return;
        }
        reuse.drop();
        ClientPortalRenderer.instance().renderNested(frame.parentStreamKey(), frame.home(), camera, frame.projection(), frame.nesting().depth(),
            frame.recursionCeiling());
    }
}
