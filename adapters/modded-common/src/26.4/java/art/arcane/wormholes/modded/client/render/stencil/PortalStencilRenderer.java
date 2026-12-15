/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: RendererUsingStencil and PortalRenderer driven from the 26.x main level pass, drawing the portal
 * opening with the Wormholes aperture mesh and handing terrain and shader specifics to backends; with a deferred shader
 * backend the IrisPortalRenderer flow renders each layer after the level and composites it from per-layer framebuffers.
 */
package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.render.CoatingUniforms;
import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.aperture.ApertureDescriptor;
import art.arcane.optics.math.Vec3d;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.render.RenderPathDecision;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.WormholesClientConfig;
import art.arcane.wormholes.modded.client.render.ClientPortalRenderer;
import art.arcane.wormholes.modded.client.render.PortalCutPipelines;
import art.arcane.wormholes.modded.client.render.PortalCutStencilCaps;
import art.arcane.wormholes.modded.client.render.PortalGpuMesh;
import art.arcane.wormholes.modded.client.render.PortalPasses;
import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import art.arcane.wormholes.modded.client.render.iris.IrisClipPlanes;
import art.arcane.wormholes.modded.client.render.iris.IrisCutShading;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.slf4j.Logger;
import org.lwjgl.opengl.GL11C;

import java.util.ArrayList;
import java.util.List;

public final class PortalStencilRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final PortalStencilRenderer INSTANCE = new PortalStencilRenderer();
    private static final int MAX_DEPTH = 8;
    private static final int MAX_VIEWS_PER_FRAME = 12;
    private static final long FAILURE_RETRY_MILLIS = 5_000L;
    private static final double NEAR_CULL_BLOCKS = 0.5D;
    private static final Matrix4f IDENTITY = new Matrix4f();

    private final StencilLayers layers = new StencilLayers(MAX_DEPTH);
    private final PortalWorldRenderer world = new PortalWorldRenderer(MAX_DEPTH);
    private final DeferredLayers deferred = new DeferredLayers(MAX_DEPTH);
    private final StencilHistory history = new StencilHistory();
    private boolean pendingHistory;
    private final Matrix4f projection = new Matrix4f();
    private final List<PortalView> claimed = new ArrayList<>();
    private final List<PortalView> activeViews = new ArrayList<>();
    private final List<PortalViewSelection.Camera> selectionStack = new ArrayList<>();
    private final List<List<PortalView>> selectedViews = new ArrayList<>();
    private boolean active;
    private boolean deferredFrame;
    private Camera shadedCamera;
    private RenderTarget viewTarget;

    private boolean pipelinesReady;
    private RenderPathDecision renderPath;
    private int pipelineGeneration = -1;
    private Vec3d homeEye = Vec3d.ZERO;
    private int preparedViews;
    private long skippedViews;

    private PortalStencilRenderer() {
        for (int depth = 0; depth <= MAX_DEPTH; depth++) {
            selectedViews.add(new ArrayList<>());
        }
    }

    public static boolean hasCaps(PortalLayer layer) {
        return PortalCutStencilCaps.instance().hasCaps(layer.capKey(), layer.level());
    }

    public static PortalStencilRenderer instance() {
        return INSTANCE;
    }

    public RenderTarget viewTarget() {
        return viewTarget;
    }

    public void captureProjection(Matrix4fc matrix) {
        if (!layers.nested()) {
            projection.set(matrix);
        }
    }

    public boolean nested() {
        return layers.nested() || shadedCamera != null;
    }

    public boolean deferredActive() {
        return active && deferredFrame;
    }

    public boolean active() {
        return active;
    }

    public void extracted(ClientLevel level, LevelRenderState state, Camera camera, float partialTicks) {
        WormholesClient client = WormholesClient.instance();
        if (!active || client == null || level == null) {
            return;
        }
        CrossPortalEntities.outer(client.portalViews().current(), level, state, partialTicks);
    }

    public boolean sharedLayer() {
        return layers.nested() && world.shared();
    }

    /** Makes {@code camera} the game's camera while a pack-shaded view frame draws outside the stencil layers; returns the one it replaces. */
    public Camera shadedCamera(Camera camera) {
        Camera previous = shadedCamera;
        shadedCamera = camera;
        return previous;
    }

    public Camera camera() {
        if (shadedCamera != null) {
            return shadedCamera;
        }
        return layers.nested() ? world.camera() : null;
    }

    public String debugLine() {
        return "stencil=" + (active ? deferredFrame ? "deferred" : "on" : "off") + " views=" + claimed.size() + " skipped=" + skippedViews
            + " backends=" + PortalBackends.describe();
    }

    public int drawnViews() {
        return claimed.size();
    }

    public long skippedViews() {
        return skippedViews;
    }

    public void skipView() {
        skippedViews++;
    }

    public boolean claims(ApertureDescriptor geometry) {
        if (claimed.isEmpty()) {
            return false;
        }
        PortalSurface surface = PortalSurface.of(geometry);
        for (PortalView view : claimed) {
            if (view.surface().sameOpening(surface)) {
                return true;
            }
        }
        return false;
    }

    public boolean claimsChild(int streamKey) {
        WormholesClient client = WormholesClient.instance();
        if (client == null || activeViews.isEmpty()) {
            return false;
        }
        for (PortalView view : selectedViews.get(layers.depth())) {
            if (client.portalViews().streamKey(view) == streamKey) {
                return true;
            }
        }
        return false;
    }

    public void preparedViews(int views) {
        preparedViews = Math.clamp(views, 0, MAX_VIEWS_PER_FRAME);
    }

    public int streamedPreparationBudget() {
        return MAX_VIEWS_PER_FRAME - preparedViews;
    }

    public boolean canDrawShadedView() {
        return layers.canEnter(recursionCeiling()) && layers.remainingViews() > 0;
    }

    public PortalViewSelection.Camera currentSelection() {
        return selectionStack.getLast();
    }

    public PortalViewSelection.Camera selectionCamera(CameraRenderState camera) {
        PortalViewSelection.Camera parent = selectionStack.isEmpty() ? null : selectionStack.getLast();
        return new PortalViewSelection.Camera(new Vec3d(camera.pos.x, camera.pos.y, camera.pos.z), camera.viewRotationMatrix, projection,
            camera.cullFrustum, parent == null ? PortalViewSelection.Window.FULL : parent.window(),
            parent == null ? null : parent.exit(), ClientRenderAccess.zeroToOneDepth());
    }

    private int recursionCeiling() {
        int ceiling = MAX_DEPTH;
        for (PortalView view : activeViews) {
            ceiling = Math.min(ceiling, view.recursion());
        }
        return ceiling;
    }

    private int parentStreamKey() {
        WormholesClient client = WormholesClient.instance();
        return client == null || activeViews.isEmpty() ? 0 : client.portalViews().streamKey(activeViews.getLast());
    }

    private boolean nestedMeshes() {
        return parentStreamKey() != 0 && ClientPortalRenderer.instance().nestedViews(parentStreamKey(), world.homeLevel(), layers.depth(),
            recursionCeiling());
    }

    private void renderNestedMeshes(CameraRenderState camera) {
        // Streamed children own independent mesh revisions outside the native level callbacks.
        history.forget();
        ClientPortalRenderer.instance().renderNested(parentStreamKey(), world.homeLevel(), camera, projection, layers.depth(), recursionCeiling());
    }

    public void clear() {
        claimed.clear();
        activeViews.clear();
        selectionStack.clear();
        preparedViews = 0;
        for (List<PortalView> selected : selectedViews) {
            selected.clear();
        }
        world.close();
        deferred.close();
        history.close();
        PortalCutStencilCaps.instance().clear();
        active = false;
        deferredFrame = false;
        pipelineGeneration = -1;
    }

    public void prepareFrame(LevelRenderer renderer, CameraRenderState camera) {
        if (!layers.nested()) {
            pendingHistory = false;
            CoatingUniforms.beginFrame();
            active = beginFrame(renderer, camera);
            deferredFrame = active && PortalBackends.pipeline().deferred();
            if (!active || deferredFrame) {
                history.close();
            }
        }
    }

    public void levelChanged(Object level) {
        history.levelChanged(level);
    }

    public void renderPortals(CameraRenderState camera) {
        if (!active || deferredFrame) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        List<PortalView> visible = selectedViews.get(layers.depth());
        visible.clear();
        collect(minecraft.level, camera, visible);
        if (visible.isEmpty()) {
            if (!layers.nested()) {
                history.invalidate();
            }
            if (nestedMeshes()) {
                renderNestedMeshes(camera);
            }
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(minecraft);
        boolean root = !layers.nested();
        long tick = minecraft.level.getGameTime();
        WormholesClient client = WormholesClient.instance();
        boolean eligible = root && client != null && history.stationary(camera) && visible.size() <= layers.remainingViews()
            && !PortalShaderScope.shaders();
        if (eligible) {
            for (PortalView view : visible) {
                if (view.shaped() || !view.style().isNone() || !view.coating().isNone(view.kind() == PortalView.Kind.MIRROR)
                    || view.kind() == PortalView.Kind.CROSSING || view.surface().signedDistance(homeEye) < 0.25) {
                    eligible = false;
                    break;
                }
            }
        }
        PortalViewSelection.Camera selection = eligible ? selectionCamera(camera) : null;
        if (eligible && history.matches(main, camera, projection, visible, tick, selection, client.portalViews())) {
            pendingHistory = true;
            return;
        }
        if (root) {
            history.beginCapture(eligible);
        }

        if (layers.claimStencilClear()) {
            RenderSystem.getDevice().createCommandEncoder().clearStencilTexture(main.getDepthTexture(), (byte) 0);
        }
        int outer = layers.reference();
        long now = System.currentTimeMillis();
        int subdivisions = client == null ? WormholesClientConfig.DEFAULT_PORTAL_SHAPE_SUBDIVISIONS : client.config().portalShapeSubdivisions;
        try {
            for (PortalView view : visible) {
                if (!canEnter(view) || !layers.claimView()) {
                    history.forget();
                    continue;
                }
                try {
                    if (client != null && history.recording()) {
                        history.include(view, client.portalViews());
                    }
                    renderView(view, camera, outer, main, subdivisions);
                } catch (RuntimeException failure) {
                    history.forget();
                    view.failed(now + FAILURE_RETRY_MILLIS);
                    LOGGER.error("Unable to render the {} portal view into {}", view.kind(), view.destination().dimension().identifier(), failure);
                }
            }
            if (nestedMeshes()) {
                renderNestedMeshes(camera);
            }
        } finally {
            PortalStencil.restore(outer);
        }
        if (root && history.recording()) {
            history.capture(main, camera, projection, visible, tick, selection, world.animated());
        }
    }

    /** Reuse the open opaque pass. Depth testing keeps the home scene in front of the aperture. */
    public void drawHistory(CameraRenderState camera, RenderPass pass) {
        if (!pendingHistory || layers.nested()) {
            return;
        }
        pendingHistory = false;
        pass.setPipeline(compiled(StencilPipelines.HISTORY, pass));
        RenderSystem.bindDefaultUniforms(pass);
        history.draw(pass, camera, projection);
        for (int i = 0; i < selectedViews.get(0).size(); i++) {
            layers.claimView();
        }
    }

    public void renderDeferredPortals(CameraRenderState camera) {
        if (!active || !deferredFrame) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        int depth = layers.depth();
        List<PortalView> visible = selectedViews.get(depth);
        visible.clear();
        collect(minecraft.level, camera, visible);
        boolean meshes = depth == 0 ? ClientPortalRenderer.instance().shadedViews() : nestedMeshes();
        if (visible.isEmpty() && !meshes) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(minecraft);
        long now = System.currentTimeMillis();
        WormholesClient client = WormholesClient.instance();
        int subdivisions = client == null ? WormholesClientConfig.DEFAULT_PORTAL_SHAPE_SUBDIVISIONS : client.config().portalShapeSubdivisions;
        try {
            deferred.capture(main, depth);
            for (PortalView view : visible) {
                if (!canEnter(view) || !layers.claimView()) {
                    continue;
                }
                try {
                    renderDeferredView(view, camera, depth, main, subdivisions);
                } catch (RuntimeException failure) {
                    view.failed(now + FAILURE_RETRY_MILLIS);
                    LOGGER.error("Unable to render the {} portal view into {}", view.kind(), view.destination().dimension().identifier(), failure);
                }
            }
            if (meshes) {
                if (depth == 0) {
                    ClientPortalRenderer.instance().renderShadedViews();
                } else {
                    renderNestedMeshes(camera);
                }
            }
            if (depth == 0) {
                deferred.finish(main);
            }
        } finally {
            PortalStencil.restore(0);
        }
    }

    public void shadedView(PortalGpuMesh aperture, boolean shaped, Matrix4f apertureView, ApertureCoating coating, boolean mirror, Camera camera, Runnable render) {
        if (!layers.canEnter(recursionCeiling()) || !layers.claimView()) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        int outer = layers.depth();
        Vector4fc clipPlane = outer == 0 ? null : world.clipPlane();
        deferred.mark(outer, aperture, shaped, apertureView, projection, clipPlane, null);
        int inner = layers.enter(false);
        deferred.forget(inner);
        Camera previousCamera = shadedCamera;
        shadedCamera = camera;
        try {
            render.run();
            deferred.composite(main, inner, outer);
            deferred.coat(outer, inner, coating, mirror, aperture, shaped, apertureView, projection, clipPlane);
        } finally {
            shadedCamera = previousCamera;
            layers.exit();
            PortalStencil.restore(outer);
        }
    }

    /**
     * Draws the cut caps of the view layer the game's level renderer is drawing, if any, into its terrain pass: solid
     * and cutout caps after the solid terrain, translucent caps after the translucent terrain; with a shader pack drawing
     * the layer, into its gbuffers with the pack's terrain programs.
     */
    public void drawCutCaps(RenderPass pass, GpuSampler atlasSampler, boolean translucent) {
        PortalLayer layer = world.layer();
        if (layer == null) {
            return;
        }
        PortalView view = layer.view();
        if (view.surface().geometry().mirror()) {
            return;
        }
        PortalCutStencilCaps.instance().draw(layer.capKey(), layer.level(), layer.worldClipPlane(),
            view.toDestination().box(view.surface().area()), layer.camera().pos, layer.camera().viewRotationMatrix, atlasSampler, pass, translucent,
            PortalBackends.pipeline().deferred() ? IrisCutShading.INSTANCE : PortalCutPipelines.INSTANCE);
    }

    public StreamedScope streamedScope() {
        return new StreamedScope(layers.reference());
    }

    public void captureShadedLayer() {
        deferred.capture(ClientRenderAccess.mainTarget(Minecraft.getInstance()), layers.depth());
    }

    public boolean clearsLayer() {
        return !deferredFrame && (layers.nested() || active);
    }

    public void clearLayer(Vector4fc fogColor) {
        if (!clearsLayer()) {
            return;
        }
        RenderTarget main = ClientRenderAccess.mainTarget(Minecraft.getInstance());
        if (!layers.nested()) {
            RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(main.getColorTexture(), fogColor, main.getDepthTexture(), 0.0);
            return;
        }
        try (RenderPass pass = open(main, "Wormholes portal layer clear")) {
            PortalViewSelection.Window window = currentSelection().window();
            int left = Math.max(0, (int) Math.floor((window.minX() + 1) * 0.5 * main.width) - 1);
            int bottom = Math.max(0, (int) Math.floor((window.minY() + 1) * 0.5 * main.height) - 1);
            int right = Math.min(main.width, (int) Math.ceil((window.maxX() + 1) * 0.5 * main.width) + 1);
            int top = Math.min(main.height, (int) Math.ceil((window.maxY() + 1) * 0.5 * main.height) + 1);
            pass.enableScissor(left, bottom, right - left, top - bottom);
            pass.setPipeline(compiled(StencilPipelines.CLEAR, pass));
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f(),
                new Vector4f(fogColor.x(), fogColor.y(), fogColor.z(), 0.0F)));
            pass.draw(3, 1, 0, 0);
        }
    }

    private boolean beginFrame(LevelRenderer renderer, CameraRenderState camera) {
        claimed.clear();
        activeViews.clear();
        selectionStack.clear();
        preparedViews = 0;
        for (List<PortalView> selected : selectedViews) {
            selected.clear();
        }
        Minecraft minecraft = Minecraft.getInstance();
        WormholesClient client = WormholesClient.instance();
        LocalPlayer player = minecraft.player;
        if (client == null || player == null || minecraft.level == null || !(player.level() instanceof ClientLevel home)) {
            return false;
        }
        homeEye = new Vec3d(camera.pos.x, camera.pos.y, camera.pos.z);
        Vec3 eye = player.getEyePosition();
        WormholesClientConfig config = client.config();
        client.portalViews().frame(home, new Vec3d(eye.x, eye.y, eye.z), client.seamlessTravel().arms(),
            config.clientMirror && client.session().active() && client.session().has(ViewStreamCapability.CLIENT_MIRROR)
                && client.viewsAttachedTo(home), config.clientRecursion,
            client.session().portals().values(), client.seamlessTravel().crossing());
        world.beginFrame(minecraft.level, renderer, minecraft.levelExtractor);
        if (!available(minecraft)) {
            return false;
        }
        PortalBackends.pipeline().prepareViews(camera, projection);
        layers.beginFrame(MAX_VIEWS_PER_FRAME);
        long now = System.currentTimeMillis();
        for (PortalView view : client.portalViews().current()) {
            if ((view.kind() == PortalView.Kind.ARM || view.kind() == PortalView.Kind.RETURN || view.kind() == PortalView.Kind.MIRROR)
                && view.source() == minecraft.level && view.renderable(world.homeLevel(), homeEye, now)) {
                claimed.add(view);
            }
        }
        return true;
    }

    private boolean available(Minecraft minecraft) {
        RenderPathDecision decision = PortalBackends.decision();
        if (!decision.equals(renderPath)) {
            renderPath = decision;
            LOGGER.info("Portal views: {} on {}", decision.describe(), PortalBackends.describe());
        }
        if (!decision.stencilViews() || !PortalStencil.available(ClientRenderAccess.mainTarget(minecraft))) {
            return false;
        }
        int generation = PortalClipShaders.generation();
        if (generation != pipelineGeneration) {
            pipelineGeneration = generation;
            world.close();
            deferred.close();
            history.close();
            pipelinesReady = true;
            try (PortalShaderScope scope = PortalShaderScope.rendering()) {
                List<RenderPipeline> pipelines = new ArrayList<>(StencilPipelines.ALL);
                pipelines.addAll(PortalCutPipelines.all());
                pipelines.add(RenderPipelines.TRACY_BLIT);
                for (RenderPipeline pipeline : pipelines) {
                    if (RenderSystem.getCompiledPipelineNullable(pipeline, PortalPasses.layout(ClientRenderAccess.mainTarget(minecraft)).subpass(0)) == null) {
                        pipelinesReady = false;
                        LOGGER.warn("Portal views fall back to streamed meshes: pipeline {} did not compile", pipeline.getLocation());
                    }
                }
            }
        }
        return pipelinesReady;
    }

    private void collect(ClientLevel level, CameraRenderState camera, List<PortalView> visible) {
        WormholesClient client = WormholesClient.instance();
        if (client == null || level == null) {
            return;
        }
        long now = System.currentTimeMillis();
        double range = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0D;
        PortalViewSelection.Camera selection = selectionCamera(camera);
        List<PortalView> nested = activeViews.isEmpty() ? List.of() : client.portalViews().children(activeViews.getLast());
        PortalViewSelection.collect(nested, client.portalViews().current(),
            new PortalViewSelection.Options(level, layers.depth(), recursionCeiling(), range,
                view -> view.renderable(world.homeLevel(), homeEye, now)), selection, visible);
    }

    private boolean canEnter(PortalView view) {
        if (!layers.canEnter(view.recursion())) {
            return false;
        }
        for (PortalView ancestor : activeViews) {
            if (!layers.canEnter(ancestor.recursion())) {
                return false;
            }
        }
        return true;
    }

    private void renderView(PortalView view, CameraRenderState camera, int outer, RenderTarget main, int subdivisions) {
        PortalGpuMesh mesh = view.mesh(subdivisions);
        if (mesh == null) {
            return;
        }
        boolean shaped = view.shaped();
        Matrix4f aperture = apertureView(camera, view.surface());
        try (RenderPass pass = open(main, "Wormholes portal stencil mark")) {
            PortalStencil.mark(outer);
            pass.setPipeline(compiled(StencilPipelines.mask(shaped), pass));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(aperture));
            mesh.draw(pass);
        }
        boolean outerMirrored = layers.mirrored();
        int inner = layers.enter(PortalLayerMath.mirrored(view.toDestination()));
        activeViews.add(view);
        selectionStack.add(PortalViewSelection.through(selectionCamera(camera), view));
        boolean restored = false;
        try {
            // clearLayer writes far depth and fog color together before drawing the child.
            world.render(view, camera, projection, inner, layers.mirrored(), outerMirrored);
            boolean mirror = view.kind() == PortalView.Kind.MIRROR;
            boolean coated = !view.coating().isNone(mirror);
            // The depth mesh covers exactly the marked samples. Restore the parent in the same draw.
            if (coated) {
                PortalStencil.limit(inner);
            } else {
                PortalStencil.clamp(outer);
            }
            try (RenderPass pass = open(main, "Wormholes portal stencil depth")) {
                pass.setPipeline(compiled(StencilPipelines.depth(shaped), pass));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(aperture));
                mesh.draw(pass);
            }
            restored = !coated;
            if (coated) {
                coat(main, view.coating(), mirror, mesh, shaped, aperture);
            }
        } finally {
            activeViews.removeLast();
            selectionStack.removeLast();
            layers.exit();
            if (!restored) {
                PortalStencil.clamp(outer);
                fill(main, StencilPipelines.CLAMP, "Wormholes portal stencil clamp");
            }
        }
    }

    private void renderDeferredView(PortalView view, CameraRenderState camera, int outer, RenderTarget main, int subdivisions) {
        PortalGpuMesh mesh = view.mesh(subdivisions);
        if (mesh == null) {
            return;
        }
        if (!PortalBackends.pipeline().prepareView(view)) {
            skipView();
            return;
        }
        boolean shaped = view.shaped();
        Matrix4f aperture = apertureView(camera, view.surface());
        Vector4fc clipPlane = outer == 0 ? null : world.clipPlane();
        PortalViewSelection.Camera destination = PortalViewSelection.through(selectionCamera(camera), view);
        deferred.mark(outer, mesh, shaped, aperture, projection, clipPlane, destination.window());
        RenderTarget target = main;
        if (outer == 0 && view.smallOpening(destination.window())) {
            target = deferred.scaled(main, WormholesClient.instance().config().viewResolution());
        }
        boolean outerMirrored = layers.mirrored();
        int inner = layers.enter(PortalLayerMath.mirrored(view.toDestination()));
        activeViews.add(view);
        selectionStack.add(destination);
        deferred.forget(inner);
        RenderTarget previousTarget = viewTarget;
        try {
            if (target != main) {
                viewTarget = target;
            }
            world.render(view, camera, projection, inner, layers.mirrored(), outerMirrored);
        } finally {
            viewTarget = previousTarget;
            activeViews.removeLast();
            selectionStack.removeLast();
            layers.exit();
        }
        deferred.composite(target, inner, outer);
        deferred.coat(outer, inner, view.coating(), view.kind() == PortalView.Kind.MIRROR, mesh, shaped, aperture, projection, clipPlane);
    }

    private static void coat(RenderTarget main, ApertureCoating coating, boolean mirror, PortalGpuMesh mesh, boolean shaped, Matrix4f aperture) {
        try (RenderPass pass = open(main, "Wormholes aperture coating")) {
            pass.setPipeline(compiled(StencilPipelines.coating(shaped), pass));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(aperture));
            pass.setUniform("Coating", CoatingUniforms.buffer(coating, mirror));
            mesh.draw(pass);
        }
    }

    private static void fill(RenderTarget main, RenderPipeline pipeline, String label) {
        try (RenderPass pass = open(main, label)) {
            pass.setPipeline(compiled(pipeline, pass));
            pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f(IDENTITY)));
            pass.draw(3, 1, 0, 0);
        }
    }

    private static Matrix4f apertureView(CameraRenderState camera, PortalSurface surface) {
        Matrix4d relative = new Matrix4d().translation(-camera.pos.x, -camera.pos.y, -camera.pos.z).mul(surface.model());
        return new Matrix4f(camera.viewRotationMatrix).mul(new Matrix4f(relative));
    }

    private static RenderPass open(RenderTarget main, String label) {
        return PortalPasses.open(() -> label, main);
    }

    private static CompiledRenderPipeline compiled(RenderPipeline pipeline, RenderPass pass) {
        try (PortalShaderScope scope = PortalShaderScope.rendering()) {
            return PortalPasses.compiled(pipeline, pass);
        }
    }

    public static final class StreamedScope implements AutoCloseable {
        private final IrisClipPlanes.State clipping = IrisClipPlanes.capture();
        private final boolean stencil = GL11C.glIsEnabled(GL11C.GL_STENCIL_TEST);
        private final int function = GL11C.glGetInteger(GL11C.GL_STENCIL_FUNC);
        private final int reference;
        private final int valueMask = GL11C.glGetInteger(GL11C.GL_STENCIL_VALUE_MASK);
        private final int writeMask = GL11C.glGetInteger(GL11C.GL_STENCIL_WRITEMASK);
        private final int fail = GL11C.glGetInteger(GL11C.GL_STENCIL_FAIL);
        private final int depthFail = GL11C.glGetInteger(GL11C.GL_STENCIL_PASS_DEPTH_FAIL);
        private final int depthPass = GL11C.glGetInteger(GL11C.GL_STENCIL_PASS_DEPTH_PASS);
        private final int frontFace = GL11C.glGetInteger(GL11C.GL_FRONT_FACE);

        private StreamedScope(int reference) {
            this.reference = reference;
            IrisClipPlanes.release();
            PortalStencil.restore(0);
            PortalStencil.clipping(false);
            PortalStencil.mirrored(false);
        }

        @Override
        public void close() {
            GL11C.glStencilFunc(function, reference, valueMask);
            GL11C.glStencilMask(writeMask);
            GL11C.glStencilOp(fail, depthFail, depthPass);
            if (stencil) {
                GL11C.glEnable(GL11C.GL_STENCIL_TEST);
            } else {
                GL11C.glDisable(GL11C.GL_STENCIL_TEST);
            }
            GL11C.glFrontFace(frontFace);
            clipping.restore();
        }
    }
}
