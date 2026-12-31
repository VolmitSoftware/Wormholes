package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.PortalGpuMesh;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Vector4fc;

import java.util.List;

/**
 * Draws the views after a shader pack has drawn its final image. Every destination covers the main target, so the image of
 * the level around it is kept aside and put back with the views in it.
 */
final class DeferredViewPass {
    private final ViewFrame frame;
    private final DestinationRenderer destination;
    private final LayerCompositor compositor;
    private Camera shadedCamera;

    DeferredViewPass(ViewFrame frame, DestinationRenderer destination, LayerCompositor compositor) {
        this.frame = frame;
        this.destination = destination;
        this.compositor = compositor;
    }

    void draw(CameraRenderState camera) {
        Minecraft minecraft = Minecraft.getInstance();
        ViewNesting nesting = frame.nesting();
        int depth = nesting.depth();
        List<PortalView> visible = frame.select(minecraft.level, PortalViewRenderer.instance().selectionCamera(camera));
        boolean meshes = depth == 0 ? ClientPortalRenderer.instance().shadedViews() : frame.nestedMeshes();
        if (visible.isEmpty() && !meshes) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(minecraft);
        try {
            compositor.capture(main, depth);
            for (PortalView view : visible) {
                if (!frame.canEnter(view) || !nesting.claimView()) {
                    continue;
                }
                try {
                    drawView(view, camera, main);
                } catch (RuntimeException failure) {
                    frame.failed(view, failure);
                }
            }
            if (meshes) {
                drawMeshes(camera, depth);
            }
            if (depth == 0) {
                compositor.finish(main);
            }
        } finally {
            ApertureStencil.leave(0);
        }
    }

    Camera shadedCamera() {
        return shadedCamera;
    }

    /** Makes {@code camera} the game's camera while a view is drawn outside the layers; returns the one it replaces. */
    Camera shadedCamera(Camera camera) {
        Camera previous = shadedCamera;
        shadedCamera = camera;
        return previous;
    }

    /** Saves the image of the level a streamed view shows before views inside it are drawn. */
    void capture() {
        compositor.capture(ClientRenderAccess.mainTarget(Minecraft.getInstance()), frame.nesting().depth());
    }

    /** Draws a streamed view with the shader pack: {@code render} fills the main target, which is then copied into the opening. */
    void shadedView(PortalGpuMesh mesh, boolean shaped, Matrix4f apertureView, ApertureCoating coating, boolean mirror, Camera camera, Runnable render) {
        ViewNesting nesting = frame.nesting();
        if (!nesting.canEnter(frame.recursionCeiling()) || !nesting.claimView()) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        Aperture aperture = new Aperture(mesh, shaped, apertureView);
        int outer = nesting.depth();
        Vector4fc clipPlane = enclosingPlane(outer);
        compositor.mark(outer, aperture, frame.projection(), clipPlane, null);
        int inner = nesting.enter(false);
        compositor.forget(inner);
        Camera previous = shadedCamera(camera);
        try {
            render.run();
            compositor.composite(main, inner, outer);
            compositor.coat(outer, aperture, coating, mirror, frame.projection(), clipPlane);
        } finally {
            shadedCamera(previous);
            nesting.exit();
            ApertureStencil.leave(outer);
        }
    }

    private void drawView(PortalView view, CameraRenderState camera, RenderTarget main) {
        Aperture aperture = Aperture.of(view, camera);
        if (aperture == null) {
            return;
        }
        if (!PortalBackends.pipeline().prepareView(view)) {
            frame.skip();
            return;
        }
        ViewNesting nesting = frame.nesting();
        int outer = nesting.depth();
        boolean outerMirrored = nesting.mirrored();
        Vector4fc clipPlane = enclosingPlane(outer);
        PortalViewSelection.Camera through = PortalViewSelection.through(PortalViewRenderer.instance().selectionCamera(camera), view);
        compositor.mark(outer, aperture, frame.projection(), clipPlane, through.window());
        int inner = nesting.enter(ViewTransforms.reflects(view.toDestination()));
        frame.push(view, through);
        RenderTarget target;
        try {
            compositor.forget(inner);
            target = compositor.beginView(outer, main, view, through.window());
            destination.render(view, camera, frame.projection(), inner, nesting.mirrored(), outerMirrored);
        } finally {
            compositor.endView(outer);
            frame.pop();
            nesting.exit();
        }
        compositor.composite(target, inner, outer);
        compositor.coat(outer, aperture, view.coating(), view.kind() == PortalView.Kind.MIRROR, frame.projection(), clipPlane);
    }

    private void drawMeshes(CameraRenderState camera, int depth) {
        ClientPortalRenderer renderer = ClientPortalRenderer.instance();
        if (depth == 0) {
            renderer.renderShadedViews();
        } else {
            renderer.renderNested(frame.parentStreamKey(), frame.home(), camera, frame.projection(), depth, frame.recursionCeiling());
        }
    }

    /** An opening seen through another one is cut at the plane behind that one too. */
    private Vector4fc enclosingPlane(int depth) {
        return depth == 0 ? null : destination.clipPlane();
    }
}
