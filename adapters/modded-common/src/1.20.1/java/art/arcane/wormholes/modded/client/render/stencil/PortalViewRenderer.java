package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.render.RenderPathDecision;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.slf4j.Logger;

/** Draws the levels behind the openings of a frame inside the openings. Entry point for hooks and other packages; render thread only. */
public final class PortalViewRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final PortalViewRenderer INSTANCE = new PortalViewRenderer();

    private final ViewNesting nesting = new ViewNesting(ViewFrame.MAX_DEPTH);
    private final ViewFrame frame = new ViewFrame(nesting);
    private final DestinationRenderer destination = new DestinationRenderer(frame, ViewFrame.MAX_DEPTH);
    private final InlineViewPass inline = new InlineViewPass(frame, destination);
    private RenderPathDecision renderPath;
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
    public void prepareFrame(LevelRenderer renderer, FrameCamera camera) {
        if (!nested()) {
            active = beginFrame(renderer, camera);
        }
    }

    /** Draws the views of the level being rendered. False when nothing was drawn. */
    public boolean drawViews(FrameCamera camera) {
        return active && inline.draw(camera);
    }

    /** Draws the other half of the entities that stand in an opening of the level being rendered. */
    public void drawStraddlingEntities(FrameCamera camera, PoseStack pose) {
        if (!active) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        PortalView open = destination.view();
        if (open != null) {
            StraddlingEntities.inner(open, camera.pos(), pose, buffers, camera.partialTicks());
        }
        StraddlingEntities.outer(WormholesClient.instance().portalViews().current(), minecraft.level, camera.pos(), pose, buffers,
            camera.partialTicks());
    }

    /** Clears the pixels of the open view in place of the game, which would clear the whole target. False outside of a view. */
    public boolean clearLayer() {
        if (!nested()) {
            return false;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        LayerRegion region = LayerRegion.around(frame.selection().window(), main.width, main.height);
        float[] fog = RenderSystem.getShaderFogColor();
        RenderSystem.enableScissor(region.left(), region.bottom(), region.width(), region.height());
        try {
            StencilPipelines.clear(fog[0], fog[1], fog[2]);
        } finally {
            RenderSystem.disableScissor();
        }
        return true;
    }

    public boolean nested() {
        return nesting.nested();
    }

    /** Whether the open view shows another level than the one the player is in. */
    public boolean foreignLayer() {
        Minecraft minecraft = Minecraft.getInstance();
        return nested() && minecraft.player != null && minecraft.level != minecraft.player.level();
    }

    /** Whether the main view prepares and draws streamed meshes in this frame. */
    public boolean meshViews() {
        WormholesClient client = WormholesClient.instance();
        return !nested() && (client == null
            || client.viewsAttachedTo(Minecraft.getInstance().level) && !client.seamlessTravel().view().active());
    }

    /** The camera of the open view, or null outside of one. */
    public Camera camera() {
        return destination.camera();
    }

    public boolean claims(ApertureDescriptor geometry) {
        return frame.claims(geometry);
    }

    public boolean claimsChild(int streamKey) {
        return frame.claimsChild(streamKey);
    }

    public PortalViewSelection.Camera selectionCamera(FrameCamera camera) {
        return frame.camera(new Vec3d(camera.pos().x, camera.pos().y, camera.pos().z), camera.viewRotation(), camera.frustum());
    }

    public int drawnViews() {
        return inline.drawnViews();
    }

    public String debugLine() {
        return "stencil=" + (active ? "on" : "off") + " views=" + drawnViews() + "/" + frame.claimed().size() + " skipped=" + frame.skippedViews()
            + " clip=" + (PortalClipShaders.ready() ? "shader" : "oblique") + " backends=" + PortalBackends.describe();
    }

    /** Lets go of every level after a disconnect. */
    public void clear() {
        active = false;
        frame.reset();
        inline.reset();
        destination.close();
    }

    private boolean beginFrame(LevelRenderer renderer, FrameCamera camera) {
        frame.reset();
        inline.reset();
        WormholesClient client = WormholesClient.instance();
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (client == null || player == null || minecraft.level == null || !(player.level() instanceof ClientLevel level)) {
            return false;
        }
        feedViewTree(client, player, level);
        frame.begin(minecraft.level, client.portalViews(), new Vec3d(camera.pos().x, camera.pos().y, camera.pos().z));
        if (!available(ClientRenderAccess.mainTarget(minecraft))) {
            return false;
        }
        // While a crossing shows the other side, the drawn level is not the one the player is in.
        destination.beginFrame(minecraft.level, renderer);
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
        return decision.stencilViews() && StencilTargets.available(main);
    }
}
