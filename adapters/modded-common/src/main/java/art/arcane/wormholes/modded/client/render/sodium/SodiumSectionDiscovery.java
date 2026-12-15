/*
 * Derived from Immersive Portals (https://github.com/iPortalTeam/ImmersivePortalsMod),
 * Copyright 2020 qouteall, licensed under the Apache License, Version 2.0.
 * Modified for Wormholes: ForceMainThreadRebuild and MixinSodiumFlawlessFrames, preparing resident arrival terrain and
 * presenting it on the first crossing frame.
 */
package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.SimpleFrustum;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.client.world.LevelRendererExtension;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4fc;

public final class SodiumSectionDiscovery {
    private static boolean presenting;

    private SodiumSectionDiscovery() {
    }

    public static void request(LevelRenderer renderer) {
        SodiumTerrainBackend.INSTANCE.markPortalUse();
        ((SodiumPortalRenderer) ((LevelRendererExtension) renderer).sodium$getWorldRenderer()).wormholes$discoveryArmed(true);
    }

    public static boolean presenting() {
        return presenting;
    }

    /** Prepares the arrival terrain the arriving camera will face first. */
    public static void prepareArrival(LevelRenderer renderer, Vec3 camera, Matrix4fc facing) {
        prepareArrival(renderer, camera, new SimpleFrustum(new FrustumIntersection(facing)), false);
    }

    /** Prepares every arrival section in full columns around the camera, for an arrival whose view direction is not known. */
    public static void prepareArrival(LevelRenderer renderer, Vec3 camera) {
        prepareArrival(renderer, camera, PortalClipFrustum.OPEN, true);
    }

    private static void prepareArrival(LevelRenderer renderer, Vec3 camera, Frustum facing, boolean fullColumns) {
        SodiumTerrainBackend.INSTANCE.markPortalUse();
        boolean previous = presenting;
        presenting = true;
        try {
            SodiumLayerTerrain.prepareArrival(renderer, camera, facing, fullColumns);
        } finally {
            presenting = previous;
        }
    }

    /**
     * Presents, on the first frame after a crossing, the arrival terrain the resident renderer already holds: the culling
     * graph is settled and the visible lists are collected for the arriving camera. Sections still on their way are built
     * by Sodium's own builder threads like any other, never on the render thread, those never built first until none is left.
     */
    public static void terrainReady(SodiumWorldRenderer renderer, Viewport viewport, FogParameters fog) {
        SodiumPortalRenderer world = (SodiumPortalRenderer) renderer;
        if (!world.wormholes$discoveryArmed() || SodiumLayers.slot() != 0 || PortalShaderScope.shadowPass()) {
            return;
        }
        RenderSectionManager sections = world.wormholes$sections();
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        if (internals.wormholes$culling()) {
            internals.wormholes$settleCulling();
        }
        SodiumLayerTerrain.collect(internals, sections, viewport, internals.wormholes$searchDistance(fog));
        internals.wormholes$firstBuildsPending(true);
        sections.markGraphDirty();
        world.wormholes$discoveryArmed(false);
    }
}
