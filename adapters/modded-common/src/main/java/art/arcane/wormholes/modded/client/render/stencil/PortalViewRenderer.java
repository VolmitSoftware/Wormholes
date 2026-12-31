package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.render.RenderPathDecision;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import art.arcane.wormholes.modded.client.render.CoatingUniforms;
import art.arcane.wormholes.modded.client.render.PortalGpuMesh;
import art.arcane.optics.stream.ViewStreamCapability;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4fc;
import org.slf4j.Logger;

/** Draws the levels behind the openings of a frame inside the openings. Entry point for hooks and other packages; render thread only. */
public final class PortalViewRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final PortalViewRenderer INSTANCE = new PortalViewRenderer();

    private final ViewNesting nesting = new ViewNesting(ViewFrame.MAX_DEPTH);
    private final ViewFrame frame = new ViewFrame(nesting);
    private final DestinationRenderer destination = new DestinationRenderer(frame, ViewFrame.MAX_DEPTH);
    private final LayerCompositor compositor = new LayerCompositor(ViewFrame.MAX_DEPTH);
    private final ViewReuse reuse = new ViewReuse(frame);
    private final InlineViewPass inline = new InlineViewPass(frame, destination, reuse);
    private final DeferredViewPass deferred = new DeferredViewPass(frame, destination, compositor);
    private RenderPathDecision renderPath;
    private int pipelineGeneration = -1;
    private boolean pipelinesReady;
    private boolean active;

    private PortalViewRenderer() {
    }

    public static PortalViewRenderer instance() {
        return INSTANCE;
    }

    public void captureProjection(Matrix4fc matrix) {
        if (!nested()) {
            frame.projection().set(matrix);
        }
    }

    /** Decides at the start of a frame which openings are drawn here, so that the streamed meshes leave them out. */
    public void prepareFrame(LevelRenderer renderer, CameraRenderState camera) {
        if (nested()) {
            return;
        }
        active = beginFrame(renderer, camera);
        frame.deferred(active && PortalBackends.pipeline().deferred());
        if (!active || frame.deferred()) {
            reuse.close();
        }
    }

    public void drawViews(CameraRenderState camera) {
        if (active && !frame.deferred()) {
            inline.draw(camera);
        }
    }

    public void drawDeferredViews(CameraRenderState camera) {
        if (deferredActive()) {
            deferred.draw(camera);
        }
    }

    /** Adds the entities that reach into {@code level} through an opening to its extracted state. */
    public void extracted(ClientLevel level, LevelRenderState state, Camera camera, float partialTicks) {
        if (active) {
            StraddlingEntities.outer(WormholesClient.instance().portalViews().current(), level, state, partialTicks);
        }
    }

    /** Whether {@link #clearLayer} clears in place of the game. A layer may only clear the pixels of its opening. */
    public boolean clearsLayer() {
        return active && !frame.deferred() && (nesting.nested() || ViewPasses.OWNS_ROOT_CLEAR);
    }

    public void clearLayer(Vector4fc color) {
        if (!clearsLayer()) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        if (nesting.nested()) {
            ViewPasses.clearView(main, color, LayerRegion.around(frame.selection().window(), main.width, main.height));
        } else {
            ViewPasses.clearRoot(main, color);
        }
    }

    public boolean active() {
        return active;
    }

    /** Whether a shader pack draws the views of this frame. */
    public boolean deferredActive() {
        return active && frame.deferred();
    }

    public boolean nested() {
        return nesting.nested() || deferred.shadedCamera() != null;
    }

    public boolean sharedLayer() {
        return destination.shared();
    }

    /** The camera of the open view, or null outside of one. */
    public Camera camera() {
        Camera shaded = deferred.shadedCamera();
        return shaded == null ? destination.camera() : shaded;
    }

    /** Makes {@code camera} the game's camera while a view is drawn outside the layers; returns the one it replaces. */
    public Camera shadedCamera(Camera camera) {
        return deferred.shadedCamera(camera);
    }

    public PortalLayer layer() {
        return destination.layer();
    }

    public boolean claims(ApertureDescriptor geometry) {
        return frame.claims(geometry);
    }

    public boolean claimsChild(int streamKey) {
        return frame.claimsChild(streamKey);
    }

    public PortalViewSelection.Camera currentSelection() {
        return frame.selection();
    }

    public PortalViewSelection.Camera selectionCamera(CameraRenderState camera) {
        return frame.camera(new Vec3d(camera.pos.x, camera.pos.y, camera.pos.z), camera.viewRotationMatrix, camera.cullFrustum);
    }

    public void preparedViews(int views) {
        frame.preparedViews(views);
    }

    public int streamedPreparationBudget() {
        return frame.preparationBudget();
    }

    public boolean canDrawShadedView() {
        return nesting.canEnter(frame.recursionCeiling()) && nesting.remainingViews() > 0;
    }

    public void shadedView(PortalGpuMesh aperture, boolean shaped, Matrix4f apertureView, ApertureCoating coating, boolean mirror, Camera camera,
                           Runnable render) {
        deferred.shadedView(aperture, shaped, apertureView, coating, mirror, camera, render);
    }

    public void captureShadedLayer() {
        deferred.capture();
    }

    public StreamedScope streamedScope() {
        return new StreamedScope(nesting.depth());
    }

    public int drawnViews() {
        return frame.claimed().size();
    }

    public long skippedViews() {
        return frame.skippedViews();
    }

    public void skipView() {
        frame.skip();
    }

    public String debugLine() {
        String state = deferredActive() ? "deferred" : active ? "on" : "off";
        return "stencil=" + state + " views=" + drawnViews() + " skipped=" + skippedViews() + " backends=" + PortalBackends.describe();
    }

    public ViewReuse reuse() {
        return reuse;
    }

    /** Lets go of every level and GPU object after a disconnect or a reload. */
    public void clear() {
        active = false;
        frame.reset();
        pipelineGeneration = -1;
        closeResources();
        reuse.close();
        ViewCutCaps.clear();
    }

    private boolean beginFrame(LevelRenderer renderer, CameraRenderState camera) {
        CoatingUniforms.beginFrame();
        frame.reset();
        WormholesClient client = WormholesClient.instance();
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (client == null || player == null || minecraft.level == null || !(player.level() instanceof ClientLevel level)) {
            return false;
        }
        feedViewTree(client, player, level);
        frame.begin(minecraft.level, client.portalViews(), new Vec3d(camera.pos.x, camera.pos.y, camera.pos.z));
        if (!available(ClientRenderAccess.mainTarget(minecraft))) {
            return false;
        }
        // While a crossing shows the other side, the drawn level is not the one the player is in.
        destination.beginFrame(minecraft.level, LevelEngine.home(renderer));
        PortalBackends.pipeline().prepareViews(camera, frame.projection());
        nesting.beginFrame(ViewFrame.MAX_VIEWS);
        frame.claim(minecraft.level, System.currentTimeMillis());
        return true;
    }

    private static void feedViewTree(WormholesClient client, LocalPlayer player, ClientLevel level) {
        Vec3 eye = player.getEyePosition();
        WormholesClientConfig config = client.config();
        client.portalViews().frame(level, new Vec3d(eye.x, eye.y, eye.z), client.seamlessTravel().arms(),
            config.clientMirror && client.session().active() && client.session().has(ViewStreamCapability.CLIENT_MIRROR)
                && client.viewsAttachedTo(level), config.clientRecursion,
            client.session().portals().values(), client.seamlessTravel().crossing());
    }

    // This has to be known before a view is claimed: nothing else draws a claimed opening.
    private boolean available(RenderTarget main) {
        RenderPathDecision decision = PortalBackends.decision();
        if (!decision.equals(renderPath)) {
            renderPath = decision;
            LOGGER.info("Portal views: {} on {}", decision.describe(), PortalBackends.describe());
        }
        if (!decision.stencilViews() || !StencilTargets.available(main)) {
            return false;
        }
        int generation = PortalClipShaders.generation();
        if (generation != pipelineGeneration) {
            pipelineGeneration = generation;
            closeResources();
            pipelinesReady = ViewPasses.ready(main);
        }
        return pipelinesReady;
    }

    private void closeResources() {
        destination.close();
        compositor.close();
        ViewPasses.close();
    }
}
