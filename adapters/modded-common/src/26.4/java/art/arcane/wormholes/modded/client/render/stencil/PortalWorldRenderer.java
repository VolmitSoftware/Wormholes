/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: MyGameRenderer.switchAndRenderTheWorld for the 26.x extract and render split, with per-layer
 * render state, feature dispatchers, uniforms and a camera that can roll or reflect.
 */
package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.optics.frame.Similarity;
import art.arcane.optics.math.Vec3d;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.client.render.dh.DhPortalRendering;
import art.arcane.wormholes.modded.client.world.ClientWorldLoader;
import art.arcane.wormholes.modded.mixin.client.ClientWorldCloudAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldGameRendererAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldLevelRendererAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldLightmapAccess;
import art.arcane.wormholes.modded.mixin.client.PortalGameRendererAccess;
import art.arcane.wormholes.modded.mixin.client.PortalLevelExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.PortalLevelRendererAccess;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.mixin.client.CameraPoseAccess;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import art.arcane.wormholes.modded.client.render.PortalHighlight;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector4d;
import org.joml.Vector4f;
import org.joml.Vector4fc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

final class PortalWorldRenderer {
    static final double CLIP_MARGIN = 1.0E-5D;
    private static final double SELF_HIDE_BLOCKS = 1.0D;

    private final LayerResources[] resources;
    private final ArrayList<CloudRenderer> clouds = new ArrayList<>();
    private int usedClouds;
    private final Set<ClientLevel> litLevels = Collections.newSetFromMap(new IdentityHashMap<>());
    private final ArrayDeque<LevelRenderer> renderers = new ArrayDeque<>();
    private PortalCamera camera;
    private PortalLayer currentLayer;
    private Vector4f layerClipPlane;
    private boolean shared;
    private boolean animated;
    private ClientLevel homeLevel;
    private LevelRenderer homeRenderer;
    private LevelExtractor homeExtractor;

    PortalWorldRenderer(int maxDepth) {
        resources = new LayerResources[maxDepth + 1];
    }

    void beginFrame(ClientLevel level, LevelRenderer renderer, LevelExtractor extractor) {
        usedClouds = 0;
        animated = false;
        homeLevel = level;
        homeRenderer = renderer;
        homeExtractor = extractor;
        litLevels.clear();
        for (LayerResources layer : resources) {
            if (layer != null) {
                layer.endFrame();
            }
        }
    }

    boolean animated() {
        return animated;
    }

    ClientLevel homeLevel() {
        return homeLevel;
    }

    Camera camera() {
        return camera;
    }

    /** The layer being drawn, or null outside a view. */
    PortalLayer layer() {
        return currentLayer;
    }

    Vector4fc clipPlane() {
        return layerClipPlane;
    }

    boolean shared() {
        return shared;
    }

    // CloudRenderer rotates its mesh ring on a cell change. Even siblings can wrap that
    // ring before submission, and their uniforms must survive until each parent draws.
    private CloudRenderer nextClouds(CloudRenderer source) {
        if (usedClouds == clouds.size()) {
            clouds.add(new CloudRenderer());
        }
        CloudRenderer view = clouds.get(usedClouds++);
        ClientWorldCloudAccess access = (ClientWorldCloudAccess) view;
        var texture = ((ClientWorldCloudAccess) source).wormholes$texture();
        if (access.wormholes$texture() != texture) {
            access.wormholes$texture(texture);
            view.markForRebuild();
        }
        return view;
    }

    void close() {
        clouds.forEach(CloudRenderer::close);
        clouds.clear();
        usedClouds = 0;
        for (int depth = 0; depth < resources.length; depth++) {
            if (resources[depth] != null) {
                resources[depth].close();
                resources[depth] = null;
            }
        }
        litLevels.clear();
        renderers.clear();
        camera = null;
        currentLayer = null;
        layerClipPlane = null;
        shared = false;
        homeLevel = null;
        homeRenderer = null;
        homeExtractor = null;
    }

    void render(PortalView view, CameraRenderState outer, Matrix4f projection, int depth, boolean mirrored, boolean outerMirrored) {
        ClientLevel destination = view.destination();
        if (destination == homeLevel) {
            render(view, outer, projection, depth, mirrored, outerMirrored, homeRenderer, homeExtractor);
            return;
        }
        ClientWorldLoader.WorldRenderer world = ClientWorldLoader.worldRenderer(destination);
        world.attach(ClientRenderAccess.mainTarget(Minecraft.getInstance()));
        world.rendered();
        ClientWorldLoader.withWorldRenderer(destination, () -> render(view, outer, projection, depth, mirrored, outerMirrored,
            world.renderer(), world.extractor()));
    }

    private void render(PortalView view, CameraRenderState outer, Matrix4f projection, int depth, boolean mirrored, boolean outerMirrored,
                        LevelRenderer renderer, LevelExtractor extractor) {
        Minecraft minecraft = Minecraft.getInstance();
        GameRenderer gameRenderer = minecraft.gameRenderer;
        ClientLevel destination = view.destination();
        ClientLevel previousLevel = minecraft.level;
        LayerResources layer = resources(depth);
        Similarity toDestination = view.toDestination();
        var selection = PortalStencilRenderer.instance().currentSelection();
        Vec3d inner = selection.eye();
        Vec3 innerPosition = new Vec3(inner.x(), inner.y(), inner.z());
        Matrix4f view3 = new Matrix4f(selection.view());
        Vector4d worldPlane = PortalLayerMath.destinationPlane(view.surface(), toDestination, CLIP_MARGIN);
        Vector4f clipPlane = PortalLayerMath.clipPlane(PortalLayerMath.viewPlane(worldPlane, inner, view3), projection);
        Frustum frustum = selection.frustum();
        EnvironmentAttributeProbe probe = ClientWorldLoader.portalProbe(destination, innerPosition);
        LocalPlayer player = minecraft.player;
        PortalCamera portalCamera = layer.camera();
        portalCamera.place(destination, player, innerPosition, view3, projection, frustum, probe,
            showsPlayer(view, player, destination, innerPosition));
        CameraPoseAccess pose = (CameraPoseAccess) (Camera) portalCamera;
        Vec3d sample = view.exit().fogSample(inner);
        pose.wormholes$position(new Vec3(sample.x(), sample.y(), sample.z()));
        try {
            pose.wormholes$fogType(pose.wormholes$calculateFogType());
        } finally {
            pose.wormholes$position(innerPosition);
        }
        boolean sharedRenderer = renderer == homeRenderer || renderers.contains(renderer);
        LevelRenderState state = layer.state();
        PortalLevelRendererAccess rendererAccess = (PortalLevelRendererAccess) renderer;
        PortalLevelExtractorAccess extractorAccess = (PortalLevelExtractorAccess) extractor;
        PortalGameRendererAccess gameAccess = (PortalGameRendererAccess) gameRenderer;
        ClientWorldGameRendererAccess lightAccess = (ClientWorldGameRendererAccess) gameRenderer;
        LevelRenderState previousRendererState = rendererAccess.wormholes$portalState();
        LevelRenderState previousExtractorState = extractorAccess.wormholes$portalState();
        ClientWorldLevelRendererAccess worldAccess = (ClientWorldLevelRendererAccess) renderer;
        CloudRenderer previousClouds = renderer.cloudRenderer();
        LevelTargetBundle previousTargets = rendererAccess.wormholes$targets();
        SubmitNodeStorage previousSubmits = rendererAccess.wormholes$submits();
        FeatureRenderDispatcher previousFeatures = rendererAccess.wormholes$features();
        ObjectArrayList<SectionRenderDispatcher.RenderSection> previousVisible = renderer.visibleSections();
        ObjectArrayList<SectionRenderDispatcher.RenderSection> previousNearby = renderer.nearbyVisibleSections();
        boolean previousOutline = rendererAccess.wormholes$entityOutline();
        Lightmap previousLightmap = lightAccess.wormholes$lightmap();
        GpuBuffer previousGlobals = RenderSystem.getGlobalSettingsUniform();
        GpuBufferSlice previousProjection = RenderSystem.getProjectionMatrixBuffer();
        ProjectionType previousProjectionType = RenderSystem.getProjectionType();
        GpuBufferSlice previousFog = RenderSystem.getShaderFog();
        boolean previousRenderingLevel = RenderSystem.isRenderingLevel;
        PortalCamera previousCamera = camera;
        Vector4f previousClipPlane = layerClipPlane;
        boolean previousShared = shared;
        Lighting lighting = gameAccess.wormholes$lighting();
        boolean changeLighting = destination.dimensionType().cardinalLightType() != previousLevel.dimensionType().cardinalLightType();
        DeltaTracker deltaTracker = minecraft.getDeltaTracker();
        float partialTicks = deltaTracker.getGameTimeDeltaPartialTick(false);
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        TerrainBackend terrain = PortalBackends.terrain();
        PipelineBackend pipeline = PortalBackends.pipeline();
        boolean deferred = pipeline.deferred();
        PortalLayer portalLayer = null;
        PortalLayer previousLayer = currentLayer;
        boolean contextPushed = false;
        boolean terrainStarted = false;
        boolean pipelineStarted = false;
        try (DhPortalRendering.Scope dhContext = DhPortalRendering.open(view, destination, view3, projection, partialTicks, worldPlane, inner)) {
            modelView.pushMatrix().identity();
            minecraft.level = destination;
            camera = portalCamera;
            layerClipPlane = clipPlane;
            shared = sharedRenderer;
            renderers.push(renderer);
            try {
                ClientWorldLoader.pushRenderContext(destination);
                contextPushed = true;
                Lightmap lightmap = ClientWorldLoader.lightmap(destination);
                if (lightmap != previousLightmap) {
                    lightAccess.wormholes$lightmap(lightmap);
                    refreshLightmap(gameRenderer, destination, lightmap, layer);
                }
                if (changeLighting) {
                    lighting.updateLevel(destination.dimensionType().cardinalLightType());
                }
                FogData fog = gameAccess.wormholes$fogRenderer().setupFog(portalCamera, minecraft.options.getEffectiveRenderDistance(), deltaTracker,
                    gameRenderer.bossOverlayWorldDarkening(partialTicks), destination, false);
                fillCamera(state.cameraRenderState, outer, portalCamera, innerPosition, view3, projection, frustum, fog);
                GpuBufferSlice fogSlice = layer.fog(fog);
                updateGlobals(layer, gameRenderer.gameRenderState(), destination, partialTicks, innerPosition);
                RenderSystem.setProjectionMatrix(layer.projection(projection, clipPlane), ProjectionType.PERSPECTIVE);
                RenderSystem.setShaderFog(fogSlice);
                worldAccess.wormholes$levelRenderState(state);
                ((ClientWorldExtractorAccess) extractor).wormholes$levelRenderState(state);
                rendererAccess.wormholes$targets(layer.targets());
                rendererAccess.wormholes$submits(layer.submits());
                rendererAccess.wormholes$features(layer.features(minecraft));
                rendererAccess.wormholes$visibleSections(layer.visible());
                rendererAccess.wormholes$nearbyVisibleSections(layer.nearby());
                PortalStencil.mirrored(mirrored);
                if (!deferred) {
                    PortalStencil.clipping(true);
                    PortalStencil.limit(depth);
                }
                portalLayer = new PortalLayer(depth, view, destination, renderer, sharedRenderer, state.cameraRenderState, worldPlane, clipPlane,
                    layer.visible(), layer.nearby());
                currentLayer = portalLayer;
                terrain.beginLayer(portalLayer);
                terrainStarted = true;
                pipeline.beginLayer(portalLayer);
                pipelineStarted = true;
                if (destination == homeLevel) {
                    extractor.extract(deltaTracker, portalCamera, partialTicks);
                } else {
                    WormholesClient.instance().seamlessTravel().residents().extractParticles(destination, innerPosition,
                        () -> extractor.extract(deltaTracker, portalCamera, partialTicks));
                }
                state.playerCompiledSectionCallback = null;
                state.shouldShowEntityOutlines = false;
                CrossPortalEntities.inner(view, state, previousLevel, partialTicks);
                PortalHighlight highlight = depth == 1 ? PortalHighlight.forSurface(view.surface().geometry()) : null;
                if (highlight != null) {
                    highlight.submit(state, layer.submits());
                }
                animated |= !state.entityRenderStates.isEmpty() || !state.blockEntityRenderStates.isEmpty()
                    || !state.particlesRenderState.particles.isEmpty() || !state.blockBreakingRenderStates.isEmpty()
                    || !state.weatherRenderState.rainColumns.isEmpty() || !state.weatherRenderState.snowColumns.isEmpty();
                CloudRenderer viewClouds = nextClouds(previousClouds);
                worldAccess.wormholes$cloudRenderer(viewClouds);
                try {
                    renderer.render(gameAccess.wormholes$resourcePool(), false, state.cameraRenderState, fogSlice, false);
                } finally {
                    worldAccess.wormholes$cloudRenderer(previousClouds);
                    viewClouds.endFrame();
                }
            } finally {
                try {
                    try {
                        if (pipelineStarted) {
                            pipeline.endLayer(portalLayer);
                        }
                    } finally {
                        if (terrainStarted) {
                            terrain.endLayer(portalLayer);
                        }
                    }
                } finally {
                    if (!deferred) {
                        PortalStencil.clipping(depth > 1);
                    }
                    PortalStencil.mirrored(outerMirrored);
                    rendererAccess.wormholes$visibleSections(previousVisible);
                    rendererAccess.wormholes$nearbyVisibleSections(previousNearby);
                    rendererAccess.wormholes$features(previousFeatures);
                    rendererAccess.wormholes$submits(previousSubmits);
                    rendererAccess.wormholes$targets(previousTargets);
                    rendererAccess.wormholes$entityOutline(previousOutline);
                    ((ClientWorldExtractorAccess) extractor).wormholes$levelRenderState(previousExtractorState);
                    worldAccess.wormholes$levelRenderState(previousRendererState);
                    RenderSystem.isRenderingLevel = previousRenderingLevel;
                    RenderSystem.setShaderFog(previousFog);
                    RenderSystem.setProjectionMatrix(previousProjection, previousProjectionType);
                    RenderSystem.setGlobalSettingsUniform(previousGlobals);
                    if (changeLighting) {
                        lighting.updateLevel(previousLevel.dimensionType().cardinalLightType());
                    }
                    lightAccess.wormholes$lightmap(previousLightmap);
                    if (contextPushed) {
                        ClientWorldLoader.popRenderContext();
                    }
                    renderers.pop();
                    shared = previousShared;
                    layerClipPlane = previousClipPlane;
                    currentLayer = previousLayer;
                    camera = previousCamera;
                    minecraft.level = previousLevel;
                    modelView.popMatrix();
                    Camera restored = gameRenderer.mainCamera();
                    minecraft.getEntityRenderDispatcher().prepare(restored, minecraft.crosshairPickEntity);
                    minecraft.getBlockEntityRenderDispatcher().prepare(restored.position());
                }
            }
        }
    }

    private LayerResources resources(int depth) {
        LayerResources layer = resources[depth];
        if (layer == null) {
            layer = new LayerResources();
            resources[depth] = layer;
        }
        return layer;
    }

    private void refreshLightmap(GameRenderer gameRenderer, ClientLevel destination, Lightmap lightmap, LayerResources layer) {
        if (!litLevels.add(destination)) {
            return;
        }
        ClientWorldGameRendererAccess access = (ClientWorldGameRendererAccess) gameRenderer;
        ((ClientWorldLightmapAccess) access.wormholes$lightmapExtractor()).wormholes$needsUpdate(true);
        access.wormholes$lightmapExtractor().extract(layer.light(), 1.0F);
        lightmap.render(layer.light());
    }

    private static void updateGlobals(LayerResources layer, GameRenderState game, ClientLevel destination, float partialTicks, Vec3 camera) {
        Minecraft minecraft = Minecraft.getInstance();
        layer.globals().update(ClientRenderAccess.mainTarget(minecraft).width, ClientRenderAccess.mainTarget(minecraft).height,
            game.optionsRenderState.glintStrength, destination.getGameTime(), partialTicks, game.optionsRenderState.menuBackgroundBlurriness,
            camera, game.optionsRenderState.textureFiltering == TextureFilteringMethod.RGSS);
    }

    private static void fillCamera(CameraRenderState target, CameraRenderState outer, PortalCamera camera, Vec3 position, Matrix4f view,
                                   Matrix4f projection, Frustum frustum, FogData fog) {
        target.pos = position;
        target.blockPos = BlockPos.containing(position);
        target.xRot = camera.xRot();
        target.yRot = camera.yRot();
        target.initialized = true;
        target.isPanoramicMode = false;
        target.isFrustumCaptured = true;
        target.isFirstPerson = outer.isFirstPerson;
        target.smartCull = false;
        target.orientation.set(camera.rotation());
        target.cameraEntityPartialTicks = outer.cameraEntityPartialTicks;
        target.cullFrustum = frustum;
        target.fogType = camera.getFogType();
        target.fogData = fog;
        target.hudFov = outer.hudFov;
        target.depthFar = outer.depthFar;
        target.projectionMatrix.set(projection);
        target.viewRotationMatrix.set(view);
        target.entityRenderState = outer.entityRenderState;
    }

    private static boolean showsPlayer(PortalView view, LocalPlayer player, ClientLevel destination, Vec3 camera) {
        return selfVisible(view.kind(), WormholesClient.instance().config().selfReflection) && detached(player, destination, camera);
    }

    static boolean selfVisible(PortalView.Kind kind, boolean selfReflection) {
        return switch (kind) {
            case MIRROR -> selfReflection;
            case ARM, RETURN, CROSSING -> true;
        };
    }

    private static boolean detached(LocalPlayer player, ClientLevel destination, Vec3 camera) {
        return player == null || player.level() != destination || detached(player.getEyePosition(), camera);
    }

    static boolean detached(Vec3 eye, Vec3 camera) {
        return eye.distanceToSqr(camera) > SELF_HIDE_BLOCKS * SELF_HIDE_BLOCKS;
    }
}
