/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: SodiumInterface.switchContextWithCurrentWorldRenderer and MixinSodiumRenderSectionManager for
 * Sodium 0.9, swapping the render lists, culling tree, fog, terrain uniforms and draw flags of the layer's own Sodium
 * renderer and building a synchronous, plane-clipped render list for the portal camera.
 */
package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import art.arcane.wormholes.modded.client.render.stencil.PortalStencilRenderer;
import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.FallbackVisibleChunkCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.trigger.CameraMovement;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.SimpleFrustum;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.client.util.GameRendererStorage;
import net.caffeinemc.mods.sodium.client.world.LevelRendererExtension;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Vector3d;

final class SodiumLayerTerrain implements LayerContextStack.Context<SodiumTerrainState> {
    private static final long SWEEP_INTERVAL_NANOS = 100_000_000L;
    private static final float ARRIVAL_MARGIN_BLOCKS = 32.0F;

    private final PortalLayer layer;
    private final LevelRendererExtension renderer;
    private final SodiumPortalRenderer world;
    private final RenderSectionManager sections;
    private final SodiumPortalSections internals;
    private final SodiumPortalUniforms buffers;

    SodiumLayerTerrain(PortalLayer layer, LevelRendererExtension renderer) {
        this.layer = layer;
        this.renderer = renderer;
        world = (SodiumPortalRenderer) renderer.sodium$getWorldRenderer();
        sections = world.wormholes$sections();
        if (sections == null) {
            throw new IllegalStateException("Sodium has no terrain for " + layer.level().dimension().identifier());
        }
        internals = (SodiumPortalSections) sections;
        buffers = (SodiumPortalUniforms) world.wormholes$uniforms();
    }

    static void reloadIfResized(SodiumWorldRenderer renderer) {
        if (((SodiumPortalRenderer) renderer).wormholes$renderDistance() != Minecraft.getInstance().options.getEffectiveRenderDistance()) {
            renderer.reload();
        }
    }

    static void collect(SodiumPortalSections internals, RenderSectionManager sections, Viewport viewport, float distance) {
        FallbackVisibleChunkCollector visible = new FallbackVisibleChunkCollector(viewport, distance, SodiumLayers.nextFrame(),
            internals.wormholes$storage(), internals.wormholes$regions(), internals.wormholes$level());
        internals.wormholes$renderable().prepareForTraversal();
        internals.wormholes$renderable().traverse(visible, viewport, distance, SodiumClientMod.options().performance.useSphericalRenderFog);
        internals.wormholes$renderLists(visible.createRenderLists(viewport));
        visible.prepareForTraversal();
        internals.wormholes$renderTree(visible);
    }

    static void prepareArrival(LevelRenderer renderer, Vec3 position, Frustum facing, boolean fullColumns) {
        LevelRendererExtension extension = (LevelRendererExtension) renderer;
        SodiumWorldRenderer sodium = extension.sodium$getWorldRenderer();
        reloadIfResized(sodium);
        SodiumPortalRenderer world = (SodiumPortalRenderer) sodium;
        RenderSectionManager sections = world.wormholes$sections();
        if (sections == null) {
            return;
        }
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        world.wormholes$processChunkEvents();
        Vector3d origin = new Vector3d(position.x, position.y, position.z);
        long section = section(origin);
        SodiumArrivalPreparation preparation = internals.wormholes$arrivalPreparation();
        // Keep the revision we actually inspected. Edits during build or upload require another sweep.
        long revision = internals.wormholes$terrainRevision();
        if (!preparation.needed(section, revision) || !world.wormholes$claimBuild()) {
            return;
        }
        internals.wormholes$firstBuildsPending(true);
        Viewport open = new Viewport(PortalClipFrustum.OPEN, origin);
        float distance = internals.wormholes$buildDistance() + ARRIVAL_MARGIN_BLOCKS;
        if (fullColumns) {
            double bottom = Math.abs(position.y - internals.wormholes$level().getMinY());
            double top = Math.abs(position.y - (internals.wormholes$level().getMinY() + internals.wormholes$level().getHeight()));
            distance = Math.max(distance, (float) Math.max(bottom, top) + ARRIVAL_MARGIN_BLOCKS);
        }
        SodiumTerrainState state = capture(extension, world);
        try {
            Viewport arriving = new Viewport(facing, origin);
            boolean complete = build(world, open, arriving, origin, true, distance);
            // Sizes the draw batches and the shared index buffer for the arriving camera and compiles the pipelines it will draw with,
            // work the swap frame would otherwise do.
            collect(internals, sections, arriving, distance);
            sodium.prepareChunkRendering(null, origin.x, origin.y, origin.z);
            boolean compiled = !(sections.getChunkRenderer() instanceof SodiumPortalDraws chunks) || SodiumTerrainPrograms.compileNext(chunks.wormholes$draws());
            preparation.prepared(section, revision, complete && compiled);
        } finally {
            restore(extension, world, state);
        }
    }


    PortalLayer layer() {
        return layer;
    }

    @Override
    public SodiumTerrainState capture() {
        return capture(renderer, world);
    }

    @Override
    public void restore(SodiumTerrainState state) {
        restore(renderer, world, state);
    }

    void prepare() {
        CameraRenderState camera = layer.camera();
        Vec3 position = camera.pos;
        Vector3d origin = new Vector3d(position.x, position.y, position.z);
        FrustumIntersection frustum = new FrustumIntersection(PortalStencilRenderer.instance().currentSelection().window()
            .crop(camera.projectionMatrix).mul(camera.viewRotationMatrix));
        Viewport viewport = new Viewport(PortalClipFrustum.clipped(new SimpleFrustum(frustum), layer.worldClipPlane(), position.x, position.y,
            position.z), origin);
        FogParameters fog = ((GameRendererStorage) Minecraft.getInstance().gameRenderer).sodium$getFogParameters();
        world.wormholes$fog(fog);
        buffers.wormholes$written(false);
        if (!layer.shared() && world.wormholes$claimBuild()) {
            build(world, viewport, viewport, origin, false, internals.wormholes$buildDistance());
        }
        collect(internals, sections, viewport, internals.wormholes$searchDistance(fog));
        sections.tickVisibleRenders();
    }

    private static boolean build(SodiumPortalRenderer world, Viewport viewport, Viewport facing, Vector3d origin, boolean arrival, float distance) {
        RenderSectionManager sections = world.wormholes$sections();
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        UniformBufferManager uniforms = world.wormholes$uniforms();
        if (internals.wormholes$culling()) {
            internals.wormholes$settleCulling();
        }
        world.wormholes$processChunkEvents();
        sections.prepareFrame(origin);
        Vector3d last = world.wormholes$lastCamera();
        if (last != null && !last.equals(origin)) {
            sections.processGFNIMovement(new CameraMovement(last, origin));
        }
        world.wormholes$lastCamera(origin);
        sections.prepareRender();
        sections.cleanupAndFlip(uniforms);
        long section = section(origin);
        long now = System.nanoTime();
        boolean complete = false;
        if (arrival || section != world.wormholes$sweptSection()
            || sections.needsUpdate() && now - world.wormholes$sweptAt() >= SWEEP_INTERVAL_NANOS) {
            Viewport open = new Viewport(PortalClipFrustum.OPEN, origin);
            SodiumTaskSweep.Work work = SodiumTaskSweep.collect(internals, open, distance, facing);
            internals.wormholes$taskLists(work.pending());
            complete = work.complete();
            world.wormholes$swept(section, now);
            internals.wormholes$graphUpdated();
        }
        sections.updateChunks(viewport, false);
        sections.processChunkBuilds(viewport, uniforms);
        return complete;
    }

    private static long section(Vector3d origin) {
        return SectionPos.asLong(SectionPos.posToSectionCoord(origin.x), SectionPos.posToSectionCoord(origin.y),
            SectionPos.posToSectionCoord(origin.z));
    }

    private static SodiumTerrainState capture(LevelRendererExtension renderer, SodiumPortalRenderer world) {
        RenderSectionManager sections = world.wormholes$sections();
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        SodiumPortalUniforms buffers = (SodiumPortalUniforms) world.wormholes$uniforms();
        boolean[] draws = sections.getChunkRenderer() instanceof SodiumPortalDraws chunks ? chunks.wormholes$draws() : null;
        return new SodiumTerrainState(internals.wormholes$renderLists(), internals.wormholes$renderTree(), world.wormholes$fog(),
            buffers.wormholes$data(), buffers.wormholes$written(), renderer.sodium$getMatrices(), draws);
    }

    private static void restore(LevelRendererExtension renderer, SodiumPortalRenderer world, SodiumTerrainState state) {
        RenderSectionManager sections = world.wormholes$sections();
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        SodiumPortalUniforms buffers = (SodiumPortalUniforms) world.wormholes$uniforms();
        internals.wormholes$renderLists(state.lists());
        internals.wormholes$renderTree(state.tree());
        world.wormholes$fog(state.fog());
        buffers.wormholes$data(state.uniforms());
        buffers.wormholes$written(state.uniformsWritten());
        renderer.sodium$setMatrices(state.matrices());
        if (state.draws() != null && sections.getChunkRenderer() instanceof SodiumPortalDraws chunks) {
            chunks.wormholes$draws(state.draws());
        }
    }
}
