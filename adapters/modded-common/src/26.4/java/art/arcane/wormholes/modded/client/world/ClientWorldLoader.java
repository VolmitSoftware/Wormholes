/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: render state is kept per resident client level, built on the 26.x level extractor and
 * level renderer pair, and swapped by the seamless level switch.
 */
package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumSectionDiscovery;
import art.arcane.wormholes.modded.client.render.stencil.VanillaTerrainBackend;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.WormholesClient;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldCloudAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldGameRendererAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldLevelRendererAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldLightmapAccess;
import art.arcane.wormholes.modded.mixin.client.ClientWorldMinecraftAccess;
import art.arcane.wormholes.modded.mixin.client.PreparedLevelAccess;
import art.arcane.wormholes.modded.client.ClientRenderAccess;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ChunkLoadingRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.core.SectionPos;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.function.Consumer;

public final class ClientWorldLoader {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);
    private static final Map<ClientLevel, DimensionRenderHelper> RENDER_HELPER_MAP = new IdentityHashMap<>();
    private static final Map<ClientLevel, WorldRenderer> WORLD_RENDERER_MAP = new IdentityHashMap<>();
    private static ClientLevel mainLevel;
    private static ClientLevel switchedLevel;
    private static boolean reloadingOtherWorldRenderers;
    private static boolean forceFullSectionDiscovery;
    private static int recoveryTicks;

    private ClientWorldLoader() {
    }

    public static void initializeIfNeeded() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (mainLevel != null || level == null) {
            return;
        }
        mainLevel = level;
        RENDER_HELPER_MAP.put(level, DimensionRenderHelper.installed(level));
        RenderTarget main = ClientRenderAccess.mainTarget(minecraft);
        WORLD_RENDERER_MAP.put(level, new WorldRenderer(minecraft.levelRenderer, minecraft.levelExtractor,
            ClientRenderAccess.gameState(minecraft).levelRenderState, main.width, main.height));
        FogRendererContext.initialize(level);
    }

    public static ClientLevel mainLevel() {
        return mainLevel;
    }

    public static WorldRenderer worldRenderer(ClientLevel level) {
        initializeIfNeeded();
        WorldRenderer world = WORLD_RENDERER_MAP.get(level);
        if (world == null) {
            world = createWorldRenderer(level);
            WORLD_RENDERER_MAP.put(level, world);
        }
        return world;
    }

    public static LevelRenderer residentRenderer(ClientLevel level) {
        WorldRenderer world = level == mainLevel ? null : WORLD_RENDERER_MAP.get(level);
        return world == null ? null : world.renderer;
    }

    public static List<LevelRenderer> levelRenderers() {
        List<LevelRenderer> renderers = new ArrayList<>(WORLD_RENDERER_MAP.size());
        for (WorldRenderer world : WORLD_RENDERER_MAP.values()) {
            renderers.add(world.renderer);
        }
        return renderers;
    }

    public static EnvironmentAttributeProbe probe(ClientLevel level) {
        return helper(level).probe();
    }

    public static void renderedThroughPortal(ClientLevel level, Vec3 camera) {
        if (level != mainLevel) {
            helper(level).rendered(camera);
        }
    }

    public static EnvironmentAttributeProbe portalProbe(ClientLevel level, Vec3 camera) {
        DimensionRenderHelper helper = helper(level);
        if (level != mainLevel) {
            helper.prime(camera);
            helper.rendered(camera);
        }
        return helper.probe();
    }

    public static Lightmap lightmap(ClientLevel level) {
        return helper(level).lightmap();
    }

    public static void pushRenderContext(ClientLevel level) {
        FogRendererContext.pushSwapping(level);
    }

    public static void popRenderContext() {
        FogRendererContext.popSwapping();
    }

    public static void tick() {
        for (WorldRenderer world : WORLD_RENDERER_MAP.values()) {
            if (world.streamedArrival != null) {
                world.streamedArrival.endTick();
            }
        }
        if (recoveryTicks > 0) {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level != mainLevel || minecraft.player == null
                || !StreamedArrivalTerrain.recover(minecraft, recoveryTicks)) {
                recoveryTicks = 0;
            } else {
                recoveryTicks--;
            }
        }
        for (DimensionRenderHelper helper : RENDER_HELPER_MAP.values()) {
            if (helper.level() != mainLevel) {
                helper.tickRendered();
            }
        }
    }

    /** Always on 26.4: the one terrain store a renderer keeps for the client there, Metal Shaders', is shared per renderer by MetalTerrainStore. */
    public static boolean rendererPerLevel() {
        return true;
    }

    public static void changeLevel(ClientLevel destination, Vec3 camera) {
        initializeIfNeeded();
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel source = mainLevel;
        DimensionRenderHelper helper = helper(destination);
        helper.enter(camera);
        helper.install();
        ((ClientWorldLightmapAccess) ((ClientWorldGameRendererAccess) minecraft.gameRenderer).wormholes$lightmapExtractor()).wormholes$needsUpdate(true);
        WorldRenderer previous = WORLD_RENDERER_MAP.get(source);
        WorldRenderer next = worldRenderer(destination);
        LevelRenderState mainState = ClientRenderAccess.gameState(minecraft).levelRenderState;
        LevelRenderState detached = next.state;
        next.bind(mainState);
        if (previous != null) {
            previous.bind(detached);
        }
        ClientWorldMinecraftAccess access = (ClientWorldMinecraftAccess) minecraft;
        access.wormholes$levelRenderer(next.renderer);
        access.wormholes$levelExtractor(next.extractor);
        next.attach(ClientRenderAccess.mainTarget(minecraft));
        FogRendererContext.onPlayerTeleport(destination);
        next.streamedArrival = null;
        mainLevel = destination;
    }

    static boolean compiling(SectionRenderDispatcher.RenderSection section, boolean submitted) {
        return section.hasCompileTaskScheduled();
    }

    public static void retainArrivalGeometry(ClientLevel level) {
        ArrivalExtractorAccess access = (ArrivalExtractorAccess) worldRenderer(level).extractor;
        access.wormholes$arrivalGeometryReset(false);
        access.wormholes$arrivalLevelReset(false);
    }

    public static void adoptArrival(ClientLevel prepared, ClientLevel destination, Vec3 camera) {
        initializeIfNeeded();
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel source = mainLevel;
        WorldRenderer next = WORLD_RENDERER_MAP.get(prepared);
        WorldRenderer previous = WORLD_RENDERER_MAP.get(source);
        if (next == null || previous == null || next == previous) {
            throw new IllegalStateException("Prepared arrival renderer is missing or already installed");
        }
        DimensionRenderHelper destinationHelper = helper(destination);
        DimensionRenderHelper sourceHelper = helper(source);
        next.attach(ClientRenderAccess.mainTarget(minecraft));
        destinationHelper.enter(camera);
        LevelRenderState detached = next.state;
        LevelRenderState installed = previous.state;
        LevelExtractor oldExtractor = ((PreparedLevelAccess) destination).wormholes$extractor();
        ClientWorldMinecraftAccess access = (ClientWorldMinecraftAccess) minecraft;
        try {
            ((ArrivalExtractorAccess) next.extractor).wormholes$arrivalLevel(destination);
            ((PreparedLevelAccess) destination).wormholes$extractor(next.extractor);
            next.bind(installed);
            previous.bind(detached);
            access.wormholes$levelRenderer(next.renderer);
            access.wormholes$levelExtractor(next.extractor);
            destinationHelper.install();
            ((ClientWorldLightmapAccess) ((ClientWorldGameRendererAccess) minecraft.gameRenderer).wormholes$lightmapExtractor()).wormholes$needsUpdate(true);
            FogRendererContext.onPlayerTeleport(destination);
        } catch (RuntimeException failure) {
            access.wormholes$levelRenderer(previous.renderer);
            access.wormholes$levelExtractor(previous.extractor);
            next.bind(detached);
            previous.bind(installed);
            ((ArrivalExtractorAccess) next.extractor).wormholes$arrivalLevel(prepared);
            ((PreparedLevelAccess) destination).wormholes$extractor(oldExtractor);
            sourceHelper.install();
            FogRendererContext.onPlayerTeleport(source);
            throw failure;
        }
        WORLD_RENDERER_MAP.remove(source);
        WORLD_RENDERER_MAP.remove(prepared);
        WORLD_RENDERER_MAP.put(destination, next);
        next.streamedArrival = null;
        mainLevel = destination;
        forceFullSectionDiscovery = true;
        for (ClientLevel level : new ArrayList<>(WORLD_RENDERER_MAP.keySet())) {
            if (level != destination) {
                releaseArrivalSource(level);
            }
        }
        for (ClientLevel level : List.of(source, prepared)) {
            if (level != destination) {
                releaseArrivalHelper(level);
            }
        }
        try {
            dispose(source, previous);
        } catch (RuntimeException failure) {
            LOGGER.error("Unable to release the previous arrival renderer", failure);
        }
    }

    public static void bindMainRenderer(ClientLevel level) {
        ((PreparedLevelAccess) level).wormholes$extractor(Minecraft.getInstance().levelExtractor);
    }

    public static void rebuildMainTerrain() {
        Minecraft.getInstance().levelExtractor.allChanged();
    }

    private static void releaseArrivalHelper(ClientLevel level) {
        try {
            DimensionRenderHelper old = RENDER_HELPER_MAP.remove(level);
            if (old != null) {
                old.close();
            }
            FogRendererContext.forget(level);
        } catch (RuntimeException failure) {
            LOGGER.error("Unable to release the previous arrival lighting", failure);
        }
    }

    private static void releaseArrivalSource(ClientLevel level) {
        try {
            forget(level);
        } catch (RuntimeException failure) {
            LOGGER.error("Unable to release a resident level after arrival", failure);
        }
    }

    public static void sectionDirty(int x, int y, int z) {
        Minecraft.getInstance().levelExtractor.setSectionDirty(x, y, z);
    }

    public static void forceFullSectionDiscovery() {
        forceFullSectionDiscovery = true;
    }

    /** Prepares the arrival terrain the camera will face after a seamless crossing, within the destination fog. */
    public static void prepareArrivalTerrain(ClientLevel level, Vec3 camera, Matrix4fc facing) {
        prepareArrivalTerrain(level, camera, renderer -> SodiumSectionDiscovery.prepareArrival(renderer, camera, facing));
    }

    /** Prepares every arrival section around the camera for an arrival whose view direction is not known. */
    public static void prepareArrivalTerrain(ClientLevel level, Vec3 camera) {
        prepareArrivalTerrain(level, camera, renderer -> SodiumSectionDiscovery.prepareArrival(renderer, camera));
    }

    private static void prepareArrivalTerrain(ClientLevel level, Vec3 camera, Consumer<LevelRenderer> prepare) {
        boolean streamed = !SODIUM && !PortalBackends.decision().stencilViews();
        if (!SODIUM && !streamed) {
            return;
        }
        initializeIfNeeded();
        if (level == mainLevel || switchedLevel != null && switchedLevel != level) {
            return;
        }
        WorldRenderer world = worldRenderer(level);
        Minecraft minecraft = Minecraft.getInstance();
        if (SODIUM) {
            withWorldRenderer(level, world, () -> {
                settlePendingTerrain(world.extractor, world.renderer, level, minecraft.options, ClientRenderAccess.mainCamera(minecraft),
                    minecraft.getBlockColors());
                prepare.accept(world.renderer);
            });
        } else {
            settlePendingTerrain(world.extractor, world.renderer, level, minecraft.options, ClientRenderAccess.mainCamera(minecraft),
                minecraft.getBlockColors());
            if (world.streamedArrival == null) {
                world.streamedArrival = new StreamedArrivalTerrain();
            }
            var updates = ((ArrivalExtractorAccess) world.extractor).wormholes$arrivalUpdates();
            world.streamedArrival.prepare(level, world.renderer, updates, camera);
        }
        world.rendered();
    }

    /**
     * Runs the level reset and geometry invalidation the extractor still holds, in the order its next extract would. Sodium
     * replaces its terrain store there and waits on the fences of its staging uploads, so a resident renderer has to do it
     * before the arrival build uploads into the current submit, not at its first extract after the level swap.
     */
    static void settlePendingTerrain(LevelExtractor extractor, LevelRenderer renderer, ClientLevel level, Options options, Camera camera,
                                     BlockColors colors) {
        ArrivalExtractorAccess pending = (ArrivalExtractorAccess) extractor;
        if (pending.wormholes$arrivalLevelPending()) {
            renderer.resetLevelRenderData();
            pending.wormholes$arrivalLevelReset(false);
        }
        if (pending.wormholes$arrivalGeometryPending()) {
            renderer.invalidateCompiledGeometry(level, options, camera, colors);
            pending.wormholes$arrivalGeometryReset(false);
        }
    }

    public static void beforeExtract(LevelExtractor extractor) {
        Minecraft minecraft = Minecraft.getInstance();
        if (extractor != minecraft.levelExtractor) {
            return;
        }
        chunkLayerSampler(minecraft);
        if (!forceFullSectionDiscovery || switchedLevel != null) {
            return;
        }
        if (SODIUM) {
            forceFullSectionDiscovery = false;
            SodiumSectionDiscovery.request(minecraft.levelRenderer);
            return;
        }
        LevelRenderer renderer = minecraft.levelRenderer;
        ViewArea viewArea = renderer.viewArea();
        SectionRenderDispatcher dispatcher = renderer.sectionRenderDispatcher();
        CameraRenderState camera = ClientRenderAccess.gameState(minecraft).levelRenderState.cameraRenderState;
        // Let the extractor finish any reset first. Discovering the outgoing view area loses the request.
        ArrivalExtractorAccess pending = (ArrivalExtractorAccess) extractor;
        if (viewArea == null || dispatcher == null || !camera.initialized || pending.wormholes$arrivalGeometryPending()
            || pending.wormholes$arrivalLevelPending() || viewArea.getViewDistance() != minecraft.options.getEffectiveRenderDistance()) {
            return;
        }
        forceFullSectionDiscovery = false;
        viewArea.repositionCamera(SectionPos.of(camera.pos));
        dispatcher.setCameraPosition(camera.pos);
        if (minecraft.player != null && !PortalBackends.decision().stencilViews()) {
            recoveryTicks = StreamedArrivalTerrain.recover(minecraft, StreamedArrivalTerrain.RECOVERY_TICKS)
                ? StreamedArrivalTerrain.RECOVERY_TICKS - 1 : 0;
        }
        ClientChunkCache chunks = minecraft.level.getChunkSource();
        ChunkLoadingRenderState loading = new ChunkLoadingRenderState();
        loading.addedLoadedChunks = chunks.addedLoadedChunks();
        loading.removedLoadedChunks = chunks.removedLoadedChunks();
        loading.addedEmptySections = chunks.addedEmptySections();
        loading.removedEmptySections = chunks.removedEmptySections();
        VanillaTerrainBackend.INSTANCE.arrive(renderer, camera, minecraft.options.fov().get(), loading);
    }

    /**
     * Vanilla creates the chunk layer sampler inside its main pass, but a shader pack's shadow pass draws chunk layers
     * before it. A renderer first rendered by a crossing already has compiled sections, so its first shadow pass would
     * bind a null sampler. This one only bridges that pass: the reset makes the main pass replace it with its own, so
     * filters other mods apply there (Sodium's pixel filtering mode) still reach the world.
     */
    private static void chunkLayerSampler(Minecraft minecraft) {
        ClientWorldLevelRendererAccess access = (ClientWorldLevelRendererAccess) minecraft.levelRenderer;
        if (access.wormholes$chunkLayerSampler() != null) {
            return;
        }
        OptionsRenderState options = minecraft.gameRenderer.gameRenderState().optionsRenderState;
        int anisotropy = options.textureFiltering == TextureFilteringMethod.ANISOTROPIC ? options.maxAnisotropyValue : 1;
        access.wormholes$chunkLayerSampler(RenderSystem.getDevice().createSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
            FilterMode.LINEAR, FilterMode.LINEAR, anisotropy, OptionalDouble.empty()));
        minecraft.levelExtractor.resetSampler();
    }

    public static boolean switchedTo(ClientLevel level) {
        return level != null && level == switchedLevel;
    }

    public static boolean switching() {
        return switchedLevel != null;
    }

    public static void withWorldRenderer(ClientLevel level, Runnable action) {
        WorldRenderer world = level == mainLevel && switchedLevel == null ? null : WORLD_RENDERER_MAP.get(level);
        if (world == null) {
            action.run();
            return;
        }
        withWorldRenderer(level, world, action);
    }

    public static void worldRendererReloaded(LevelExtractor extractor) {
        Minecraft minecraft = Minecraft.getInstance();
        if (reloadingOtherWorldRenderers || switchedLevel != null || extractor != minecraft.levelExtractor || mainLevel == null) {
            return;
        }
        WormholesClient client = WormholesClient.instance();
        if (client != null) {
            client.arrivals().clear();
        }
        reloadingOtherWorldRenderers = true;
        try {
            for (Map.Entry<ClientLevel, WorldRenderer> entry : new ArrayList<>(WORLD_RENDERER_MAP.entrySet())) {
                if (entry.getKey() != mainLevel) {
                    WorldRenderer world = entry.getValue();
                    world.streamedArrival = null;
                    withWorldRenderer(entry.getKey(), world, world.extractor::allChanged);
                }
            }
        } finally {
            reloadingOtherWorldRenderers = false;
        }
    }

    public static void forget(ClientLevel level) {
        if (level == mainLevel) {
            return;
        }
        WorldRenderer world = WORLD_RENDERER_MAP.remove(level);
        if (world != null) {
            dispose(level, world);
        }
        DimensionRenderHelper helper = RENDER_HELPER_MAP.remove(level);
        if (helper != null) {
            helper.close();
        }
        FogRendererContext.forget(level);
    }

    public static void cleanUp() {
        List<Map.Entry<ClientLevel, WorldRenderer>> worlds = new ArrayList<>(WORLD_RENDERER_MAP.entrySet());
        List<DimensionRenderHelper> helpers = new ArrayList<>(RENDER_HELPER_MAP.values());
        ClientLevel main = mainLevel;
        WORLD_RENDERER_MAP.clear();
        RENDER_HELPER_MAP.clear();
        mainLevel = null;
        recoveryTicks = 0;
        VanillaTerrainBackend.INSTANCE.clearArrival();
        forceFullSectionDiscovery = false;
        FogRendererContext.clear();
        RuntimeException failure = null;
        for (Map.Entry<ClientLevel, WorldRenderer> entry : worlds) {
            if (entry.getKey() == main) {
                continue;
            }
            try {
                dispose(entry.getKey(), entry.getValue());
            } catch (RuntimeException cleanup) {
                failure = record(failure, cleanup);
            }
        }
        for (DimensionRenderHelper helper : helpers) {
            try {
                helper.close();
            } catch (RuntimeException cleanup) {
                failure = record(failure, cleanup);
            }
        }
        if (failure != null) {
            LOGGER.error("Unable to release the render state of resident levels", failure);
        }
    }

    public static void endFrame() {
        // Vanilla has already ended the current renderer. It can have been a preview earlier
        // in this frame, before a crossing installed it as the main renderer.
        WorldRenderer main = WORLD_RENDERER_MAP.get(mainLevel);
        for (WorldRenderer world : WORLD_RENDERER_MAP.values()) {
            if (world.rendered) {
                world.rendered = false;
                if (world != main) {
                    world.renderer.endFrame();
                }
            }
        }
    }

    static DimensionRenderHelper helper(ClientLevel level) {
        initializeIfNeeded();
        return RENDER_HELPER_MAP.computeIfAbsent(level, DimensionRenderHelper::create);
    }

    private static WorldRenderer createWorldRenderer(ClientLevel level) {
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget main = ClientRenderAccess.mainTarget(minecraft);
        LevelRenderer renderer = new LevelRenderer(minecraft.getEntityRenderDispatcher(), minecraft.getBlockEntityRenderDispatcher(),
            minecraft.getModelManager(), minecraft.getTextureManager(), minecraft.getAtlasManager(), minecraft.getShaderManager(),
            minecraft.gameRenderer, main.width, main.height);
        LevelRenderState state = new LevelRenderState();
        ((ClientWorldLevelRendererAccess) renderer).wormholes$levelRenderState(state);
        // Vanilla builds the sky renderer in its first render, after the extract that needs it; without one that extract
        // leaves the sky unset and the renderer's first frame as the main one is drawn as a skyless dimension.
        ((ClientWorldLevelRendererAccess) renderer).wormholes$skyRenderer(new SkyRenderer(minecraft.getTextureManager(), minecraft.getAtlasManager()));
        LevelExtractor extractor = new LevelExtractor(minecraft, state, renderer);
        WorldRenderer world = new WorldRenderer(renderer, extractor, state, main.width, main.height);
        ((ClientWorldCloudAccess) renderer.cloudRenderer()).wormholes$texture(
            ((ClientWorldCloudAccess) minecraft.levelRenderer.cloudRenderer()).wormholes$texture());
        ((PreparedLevelAccess) level).wormholes$extractor(extractor);
        withWorldRenderer(level, world, () -> extractor.setLevel(level));
        return world;
    }

    private static void withWorldRenderer(ClientLevel level, WorldRenderer world, Runnable action) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientWorldMinecraftAccess access = (ClientWorldMinecraftAccess) minecraft;
        LevelRenderer previousRenderer = minecraft.levelRenderer;
        LevelExtractor previousExtractor = minecraft.levelExtractor;
        ClientLevel previousSwitched = switchedLevel;
        access.wormholes$levelRenderer(world.renderer);
        access.wormholes$levelExtractor(world.extractor);
        switchedLevel = level;
        try {
            action.run();
        } finally {
            switchedLevel = previousSwitched;
            access.wormholes$levelRenderer(previousRenderer);
            access.wormholes$levelExtractor(previousExtractor);
        }
    }

    private static void dispose(ClientLevel level, WorldRenderer world) {
        Minecraft minecraft = Minecraft.getInstance();
        try {
            withWorldRenderer(level, world, () -> world.extractor.setLevel(null));
        } finally {
            world.renderer.close();
            if (((PreparedLevelAccess) level).wormholes$extractor() == world.extractor) {
                ((PreparedLevelAccess) level).wormholes$extractor(new PreparedLevelExtractor(minecraft));
            }
        }
    }

    private static RuntimeException record(RuntimeException failure, RuntimeException cleanup) {
        if (failure == null) {
            return cleanup;
        }
        failure.addSuppressed(cleanup);
        return failure;
    }

    public static final class WorldRenderer {
        private final LevelRenderer renderer;
        private final LevelExtractor extractor;
        private LevelRenderState state;
        private int width;
        private int height;
        private boolean rendered;
        private StreamedArrivalTerrain streamedArrival;

        private WorldRenderer(LevelRenderer renderer, LevelExtractor extractor, LevelRenderState state, int width, int height) {
            this.renderer = renderer;
            this.extractor = extractor;
            this.state = state;
            this.width = width;
            this.height = height;
        }

        public LevelRenderer renderer() {
            return renderer;
        }

        public LevelExtractor extractor() {
            return extractor;
        }

        public LevelRenderState state() {
            return state;
        }

        public void rendered() {
            rendered = true;
        }

        public void attach(RenderTarget target) {
            if (width != target.width || height != target.height) {
                renderer.resize(target.width, target.height);
                width = target.width;
                height = target.height;
            }
        }

        public void bindState(LevelRenderState next) {
            ((ClientWorldLevelRendererAccess) renderer).wormholes$levelRenderState(next);
            ((ClientWorldExtractorAccess) extractor).wormholes$levelRenderState(next);
        }

        private void bind(LevelRenderState next) {
            bindState(next);
            state = next;
        }
    }
}
