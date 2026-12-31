package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.PortalHighlight;
import art.arcane.wormholes.modded.client.render.dh.DhPortalRendering;
import art.arcane.wormholes.modded.client.world.LevelScene;
import art.arcane.wormholes.modded.client.world.LevelScenes;
import art.arcane.wormholes.modded.mixin.client.SceneGameRendererAccess;
import art.arcane.wormholes.modded.mixin.client.SceneLightmapAccess;
import art.arcane.wormholes.modded.mixin.client.PortalGameRendererAccess;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4d;
import org.joml.Vector4f;
import org.joml.Vector4fc;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Draws the level behind an opening with the game's own level renderer and puts everything the game had set back. */
final class DestinationRenderer {
    static final double CLIP_MARGIN = 1.0E-5D;

    private final ViewFrame frame;
    private final LayerResources[] resources;
    private final Set<Lightmap> lit = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<LevelRenderer> drawing = Collections.newSetFromMap(new IdentityHashMap<>());
    private ClientLevel home;
    private LevelEngine homeEngine;
    private Camera camera;
    private PortalLayer layer;
    private Vector4fc clipPlane;
    private boolean shared;
    private boolean animated;

    DestinationRenderer(ViewFrame frame, int maxDepth) {
        this.frame = frame;
        resources = new LayerResources[maxDepth + 1];
    }

    void beginFrame(ClientLevel home, LevelEngine engine) {
        this.home = home;
        homeEngine = engine;
        lit.clear();
        lit.add(((SceneGameRendererAccess) Minecraft.getInstance().gameRenderer).wormholes$lightmap());
        animated = false;
        for (LayerResources layerResources : resources) {
            if (layerResources != null) {
                layerResources.endFrame();
            }
        }
        LevelCalls.beginFrame();
    }

    void render(PortalView view, CameraRenderState outer, Matrix4f projection, int depth, boolean mirrored, boolean outerMirrored) {
        ClientLevel destination = view.destination();
        if (destination == home) {
            drawLayer(view, outer, projection, depth, mirrored, outerMirrored, homeEngine);
            return;
        }
        LevelScene scene = LevelScenes.scene(destination);
        scene.fit(ClientRenderAccess.mainTarget(Minecraft.getInstance()));
        scene.drawn();
        LevelEngine engine = LevelEngine.of(scene);
        LevelScenes.show(destination, () -> drawLayer(view, outer, projection, depth, mirrored, outerMirrored, engine));
    }

    PortalLayer layer() {
        return layer;
    }

    Camera camera() {
        return camera;
    }

    Vector4fc clipPlane() {
        return clipPlane;
    }

    /** Whether the open layer borrows a renderer that a view around it is still using. */
    boolean shared() {
        return shared;
    }

    boolean animated() {
        return animated;
    }

    void close() {
        for (int depth = 0; depth < resources.length; depth++) {
            if (resources[depth] != null) {
                resources[depth].close();
                resources[depth] = null;
            }
        }
        LevelCalls.close();
        lit.clear();
        home = null;
        homeEngine = null;
    }

    private void drawLayer(PortalView view, CameraRenderState outer, Matrix4f projection, int depth, boolean mirrored, boolean outerMirrored,
                           LevelEngine engine) {
        Minecraft minecraft = Minecraft.getInstance();
        GameRenderer game = minecraft.gameRenderer;
        ClientLevel source = minecraft.level;
        ClientLevel destination = view.destination();
        float partialTicks = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        PortalViewSelection.Camera selection = frame.selection();
        Vec3 eye = new Vec3(selection.eye().x(), selection.eye().y(), selection.eye().z());
        Matrix4f rotation = new Matrix4f(selection.view());
        Vector4d worldPlane = ViewTransforms.exitPlane(view.surface(), view.toDestination(), CLIP_MARGIN);
        Vector4f clipSpacePlane = ViewTransforms.toClip(ViewTransforms.toView(worldPlane, selection.eye(), rotation), projection);
        EnvironmentAttributeProbe probe = LevelScenes.viewProbe(destination, eye);
        LayerResources layerResources = resources(depth);
        DestinationCamera destinationCamera = layerResources.camera();
        destinationCamera.place(destination, minecraft.getCameraEntity(), eye, rotation, projection, selection.frustum(), probe,
            SelfVisibility.shows(view, minecraft.player, destination, eye, WormholesClient.instance().config().selfReflection));
        LevelRenderer renderer = engine.renderer();
        LevelRenderState state = layerResources.state();
        boolean deferred = frame.deferred();

        Camera outerCamera = ClientRenderAccess.mainCamera(minecraft);
        Camera previousCamera = camera;
        PortalLayer previousLayer = layer;
        Vector4fc previousPlane = clipPlane;
        boolean previousShared = shared;
        SavedLevelState saved = SavedLevelState.capture(engine);
        try (LayerUndo undo = new LayerUndo()) {
            undo.add(() -> {
                minecraft.getEntityRenderDispatcher().prepare(outerCamera, minecraft.crosshairPickEntity);
                minecraft.getBlockEntityRenderDispatcher().prepare(outerCamera.position());
            });
            undo.add(DhPortalRendering.open(view, destination, rotation, projection, partialTicks, worldPlane, selection.eye())::close);
            RenderSystem.getModelViewStack().pushMatrix().identity();
            undo.add(() -> RenderSystem.getModelViewStack().popMatrix());

            undo.add(() -> {
                minecraft.level = source;
                camera = previousCamera;
                layer = previousLayer;
                clipPlane = previousPlane;
                shared = previousShared;
            });
            minecraft.level = destination;
            camera = destinationCamera;
            clipPlane = clipSpacePlane;
            shared = renderer == homeEngine.renderer() || drawing.contains(renderer);
            if (drawing.add(renderer)) {
                undo.add(() -> drawing.remove(renderer));
            }

            undo.add(LevelScenes.openFog(destination)::close);
            installLightmap(undo, game, destination, layerResources);
            if (destination.dimensionType().cardinalLightType() != source.dimensionType().cardinalLightType()) {
                Lighting lighting = ((PortalGameRendererAccess) game).wormholes$lighting();
                undo.add(() -> lighting.updateLevel(source.dimensionType().cardinalLightType()));
                lighting.updateLevel(destination.dimensionType().cardinalLightType());
            }

            FogData fog = LevelCalls.prepare(state.cameraRenderState, outer, destinationCamera, view, eye, rotation, projection,
                selection.frustum(), destination, partialTicks);
            undo.add(saved::restore);
            LevelCalls.globals(layerResources, destination, eye, partialTicks);
            saved.lend(layerResources, projection, clipSpacePlane, fog);

            undo.add(() -> ApertureStencil.frontFace(outerMirrored));
            ApertureStencil.frontFace(mirrored);
            if (!deferred) {
                undo.add(() -> ApertureStencil.clipping(depth > 1));
                ApertureStencil.clipping(true);
                ApertureStencil.inside(depth);
            }

            PortalLayer opened = new PortalLayer(depth, view, destination, renderer, shared, state.cameraRenderState, worldPlane, clipSpacePlane,
                layerResources.visible(), layerResources.nearby());
            layer = opened;
            TerrainBackend terrain = PortalBackends.terrain();
            terrain.beginLayer(opened);
            undo.add(() -> terrain.endLayer(opened));
            PipelineBackend pipeline = PortalBackends.pipeline();
            pipeline.beginLayer(opened);
            undo.add(() -> pipeline.endLayer(opened));

            LevelCalls.extract(engine, state, destination, destination == LevelScenes.mainLevel(), eye, destinationCamera, partialTicks);
            StraddlingEntities.inner(view, state, source, partialTicks);
            PortalHighlight highlight = depth == 1 ? PortalHighlight.forSurface(view.surface().geometry()) : null;
            if (highlight != null) {
                highlight.submit(state, layerResources.submits());
            }
            animated |= LevelCalls.animated(state);
            LevelCalls.draw(engine, state, rotation, fog);
        }
    }

    private void installLightmap(LayerUndo undo, GameRenderer game, ClientLevel destination, LayerResources layerResources) {
        SceneGameRendererAccess access = (SceneGameRendererAccess) game;
        Lightmap installed = access.wormholes$lightmap();
        Lightmap lightmap = LevelScenes.lightmap(destination);
        if (lightmap == installed) {
            return;
        }
        undo.add(() -> ((SceneGameRendererAccess) game).wormholes$lightmap(installed));
        access.wormholes$lightmap(lightmap);
        if (lit.add(lightmap)) {
            refreshLightmap(game, destination, lightmap, layerResources);
        }
    }

    private void refreshLightmap(GameRenderer game, ClientLevel level, Lightmap lightmap, LayerResources layerResources) {
        LightmapRenderStateExtractor extractor = ((SceneGameRendererAccess) game).wormholes$lightmapExtractor();
        ((SceneLightmapAccess) extractor).wormholes$needsUpdate(true);
        extractor.extract(layerResources.light(), 1.0F);
        lightmap.render(layerResources.light());
    }

    private LayerResources resources(int depth) {
        if (resources[depth] == null) {
            resources[depth] = new LayerResources();
        }
        return resources[depth];
    }
}
