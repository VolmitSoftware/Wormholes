package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.PortalPasses;
import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.renderer.state.level.CameraRenderState;

import java.util.List;

/** Shows the last image of the views while the camera stands still and nothing in it can have changed. */
public final class ViewReuse {
    private static final double CLOSEST_EYE_BLOCKS = 0.25D;

    private final ViewFrame frame;
    private final StencilHistory history = new StencilHistory();
    private boolean pending;
    private RenderTarget main;
    private CameraRenderState camera;
    private List<PortalView> visible;
    private PortalViewSelection.Camera selection;
    private long tick;

    ViewReuse(ViewFrame frame) {
        this.frame = frame;
    }

    /** True when the kept image will be shown and the views need no drawing. */
    boolean begin(RenderTarget main, CameraRenderState camera, List<PortalView> visible) {
        this.main = main;
        this.camera = camera;
        this.visible = visible;
        tick = frame.home().getGameTime();
        // This also moves the history on to the new camera, so it has to run in every frame.
        boolean still = history.stationary(camera);
        boolean eligible = still && visible.size() <= frame.nesting().remainingViews() && !PortalShaderScope.shaders() && plain(visible);
        selection = eligible ? PortalViewRenderer.instance().selectionCamera(camera) : null;
        pending = eligible && history.matches(main, camera, frame.projection(), visible, tick, selection, WormholesClient.instance().portalViews());
        if (!pending) {
            history.beginCapture(eligible);
        }
        return pending;
    }

    /** Notes what the image of this frame contains. */
    void drawing(PortalView view) {
        if (history.recording()) {
            history.include(view, WormholesClient.instance().portalViews());
        }
    }

    /** The image of this frame misses a view. */
    void spoil() {
        history.forget();
    }

    /** Forgets the kept image too. */
    void drop() {
        pending = false;
        history.invalidate();
    }

    void store(boolean moving) {
        if (history.recording()) {
            history.capture(main, camera, frame.projection(), visible, tick, selection, moving);
        }
    }

    void close() {
        pending = false;
        main = null;
        camera = null;
        visible = null;
        selection = null;
        history.close();
    }

    /** Draws the kept image inside the open pass of the root level, whose depth keeps what stands in front of an opening. */
    public void draw(CameraRenderState camera, RenderPass pass) {
        if (!pending || frame.nesting().nested()) {
            return;
        }
        pending = false;
        pass.setPipeline(PortalPasses.compiled(StencilPipelines.HISTORY, pass));
        RenderSystem.bindDefaultUniforms(pass);
        history.draw(pass, camera, frame.projection());
        for (int i = 0; i < visible.size(); i++) {
            frame.nesting().claimView();
        }
    }

    /** A block or an entity of {@code level} changed. */
    public void levelChanged(Object level) {
        history.levelChanged(level);
    }

    private boolean plain(List<PortalView> visible) {
        for (PortalView view : visible) {
            if (view.shaped() || !view.style().isNone() || !view.coating().isNone(view.kind() == PortalView.Kind.MIRROR)
                || view.kind() == PortalView.Kind.CROSSING || view.surface().signedDistance(frame.eye()) < CLOSEST_EYE_BLOCKS) {
                return false;
            }
        }
        return true;
    }
}
