package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.dh.DhPortalRendering;
import art.arcane.wormholes.modded.client.world.LevelScene;
import art.arcane.wormholes.modded.client.world.LevelScenes;
import art.arcane.wormholes.modded.mixin.client.PortalLevelRendererAccess;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector4d;
import org.joml.Vector4f;
import org.joml.Vector4fc;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;

/** Draws the level behind an opening by entering the game's level renderer again and puts everything the game had set back. */
final class DestinationRenderer {
    static final double CLIP_MARGIN = 1.0E-5D;

    private final ViewFrame frame;
    private final DestinationCamera[] cameras;
    // The light texture of each level drawn in this frame, already brought up to date.
    private final Map<ClientLevel, LightTexture> lights = new IdentityHashMap<>();
    private ClientLevel home;
    private LevelRenderer homeRenderer;
    private LevelRenderer renderer;
    private Camera camera;
    private PortalView view;

    DestinationRenderer(ViewFrame frame, int maxDepth) {
        this.frame = frame;
        cameras = new DestinationCamera[maxDepth + 1];
    }

    void beginFrame(ClientLevel home, LevelRenderer renderer) {
        this.home = home;
        homeRenderer = renderer;
        this.renderer = renderer;
        lights.clear();
        lights.put(home, Minecraft.getInstance().gameRenderer.lightTexture());
    }

    void render(PortalView view, FrameCamera outer, Matrix4f projection, int depth, boolean mirrored, boolean outerMirrored) {
        ClientLevel destination = view.destination();
        if (destination == home) {
            drawLayer(view, outer, projection, depth, mirrored, outerMirrored, homeRenderer);
            return;
        }
        LevelScene scene = LevelScenes.scene(destination);
        scene.drawn();
        LevelScenes.show(destination, () -> drawLayer(view, outer, projection, depth, mirrored, outerMirrored, scene.renderer()));
    }

    /** The view of the open layer, or null outside of one. */
    PortalView view() {
        return view;
    }

    Camera camera() {
        return camera;
    }

    /** Draws what the game still has batched, before the stencil and the camera of another view apply to it. */
    void flush() {
        Minecraft.getInstance().renderBuffers().bufferSource().endBatch();
        ((PortalLevelRendererAccess) renderer).wormholes$renderBuffers().bufferSource().endBatch();
    }

    /** Points the entity lights the way {@code level} has them, after a view left its own behind. */
    static void restoreLighting(ClientLevel level, PoseStack pose) {
        if (level.effects().constantAmbientLight()) {
            Lighting.setupNetherLevel(pose.last().pose());
        } else {
            Lighting.setupLevel(pose.last().pose());
        }
    }

    void close() {
        Arrays.fill(cameras, null);
        lights.clear();
        home = null;
        homeRenderer = null;
        renderer = null;
    }

    private void drawLayer(PortalView view, FrameCamera outer, Matrix4f projection, int depth, boolean mirrored, boolean outerMirrored,
                           LevelRenderer renderer) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel source = minecraft.level;
        ClientLevel destination = view.destination();
        float partialTicks = outer.partialTicks();
        PortalViewSelection.Camera selection = frame.selection();
        Vec3 eye = vector(selection.eye());
        Matrix4f rotation = new Matrix4f(selection.view());
        Vector4d worldPlane = ViewTransforms.exitPlane(view.surface(), view.toDestination(), CLIP_MARGIN);
        Vector4f viewPlane = ViewTransforms.toView(worldPlane, selection.eye(), rotation);
        Vector4f clipSpacePlane = ViewTransforms.toClip(viewPlane, projection);
        boolean clips = PortalClipShaders.ready();
        Matrix4f lens = clips ? projection : ObliqueProjection.of(projection, viewPlane);
        DestinationCamera destinationCamera = camera(depth);
        destinationCamera.place(destination, minecraft.getCameraEntity(), eye, vector(view.exit().fogSample(selection.eye())), rotation,
            SelfVisibility.shows(view, minecraft.player, destination, eye, WormholesClient.instance().config().selfReflection));
        PoseStack pose = new PoseStack();
        pose.last().pose().set(rotation);
        rotation.normal(pose.last().normal());
        LightTexture light = lights.computeIfAbsent(destination, LevelScenes::lightTexture);

        LevelRenderer previousRenderer = this.renderer;
        Camera previousCamera = camera;
        PortalView previousView = this.view;
        Vector4fc previousPlane = PortalClipState.current();
        SavedLevelState saved = SavedLevelState.capture(renderer);
        try (LayerUndo undo = new LayerUndo()) {
            undo.add(() -> {
                minecraft.getEntityRenderDispatcher().prepare(source, outer.camera(), minecraft.crosshairPickEntity);
                minecraft.getBlockEntityRenderDispatcher().prepare(source, outer.camera(), minecraft.hitResult);
                RenderSystem.setShaderGameTime(source.getGameTime(), partialTicks);
            });
            undo.add(DhPortalRendering.open(view, destination, rotation, projection, partialTicks, worldPlane, selection.eye())::close);
            undo.add(() -> {
                minecraft.level = source;
                this.renderer = previousRenderer;
                camera = previousCamera;
                this.view = previousView;
            });
            minecraft.level = destination;
            this.renderer = renderer;
            camera = destinationCamera;
            this.view = view;

            undo.add(saved::restore);
            saved.lend(light, selection.frustum(), lens, new Matrix3f(pose.last().normal()).invert());
            PoseStack modelView = RenderSystem.getModelViewStack();
            modelView.pushPose();
            undo.add(() -> {
                modelView.popPose();
                RenderSystem.applyModelViewMatrix();
            });
            modelView.setIdentity();
            RenderSystem.applyModelViewMatrix();

            undo.add(() -> {
                ApertureStencil.frontFace(outerMirrored);
                ApertureStencil.clipping(clips && depth > 1);
                PortalClipState.set(previousPlane);
            });
            ApertureStencil.frontFace(mirrored);
            ApertureStencil.clipping(clips);
            PortalClipState.set(clips ? clipSpacePlane : null);
            ApertureStencil.inside(depth);

            PortalLayer layer = new PortalLayer(depth, view, destination, renderer, renderer == homeRenderer,
                new FrameCamera(destinationCamera, eye, rotation, projection, selection.frustum(), partialTicks), worldPlane, clipSpacePlane);
            TerrainBackend terrain = PortalBackends.terrain();
            terrain.beginLayer(layer);
            undo.add(() -> terrain.endLayer(layer));
            PipelineBackend pipeline = PortalBackends.pipeline();
            pipeline.beginLayer(layer);
            undo.add(() -> pipeline.endLayer(layer));
            PortalFrameHooks.enterLayer();
            undo.add(PortalFrameHooks::exitLayer);
            renderer.renderLevel(pose, partialTicks, Util.getNanos(), false, destinationCamera, minecraft.gameRenderer, light, lens);
            flush();
        }
    }

    private DestinationCamera camera(int depth) {
        if (cameras[depth] == null) {
            cameras[depth] = new DestinationCamera();
        }
        return cameras[depth];
    }

    private static Vec3 vector(Vec3d point) {
        return new Vec3(point.x(), point.y(), point.z());
    }
}
