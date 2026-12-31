package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import net.caffeinemc.mods.sodium.client.world.LevelRendererExtension;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/** Builds the terrain around an arrival on a renderer that no view draws yet, a frame's budget at a time. */
final class SodiumArrivalBuild {
    private static final float MARGIN_BLOCKS = 32.0F;

    private SodiumArrivalBuild() {
    }

    static void prepare(LevelRenderer renderer, Vec3 position, Frustum facing, boolean fullColumns) {
        LevelRendererExtension extension = (LevelRendererExtension) renderer;
        SodiumWorldRenderer sodium = extension.sodium$getWorldRenderer();
        SodiumViewTerrain.reloadIfResized(sodium);
        SodiumPortalRenderer world = (SodiumPortalRenderer) sodium;
        RenderSectionManager sections = world.wormholes$sections();
        if (sections == null) {
            return;
        }
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        world.wormholes$processChunkEvents();
        Vector3d origin = new Vector3d(position.x, position.y, position.z);
        long section = SodiumTerrainBuild.sectionKey(origin);
        SodiumArrivalPreparation preparation = internals.wormholes$arrivalPreparation();
        // Keep the revision we actually inspected. Edits during build or upload require another sweep.
        long revision = internals.wormholes$terrainRevision();
        if (!preparation.needed(section, revision) || !world.wormholes$claimBuild()) {
            return;
        }
        internals.wormholes$firstBuildsPending(true);
        Viewport open = new Viewport(HalfSpaceFrustum.OPEN, origin);
        Viewport arriving = new Viewport(facing, origin);
        float distance = distance(internals, position, fullColumns);
        SodiumTerrainState state = SodiumViewTerrain.save(extension);
        try {
            SodiumDevice.managed(() -> {
                boolean complete = SodiumTerrainBuild.run(world, open, arriving, origin, true, distance);
                boolean compiled = SodiumArrivalPrograms.ready(sodium, arriving, origin, distance);
                preparation.prepared(section, revision, complete && compiled);
            });
        } finally {
            SodiumViewTerrain.load(extension, state);
        }
    }

    private static float distance(SodiumPortalSections sections, Vec3 position, boolean fullColumns) {
        float distance = sections.wormholes$buildDistance() + MARGIN_BLOCKS;
        if (!fullColumns) {
            return distance;
        }
        ClientLevel level = sections.wormholes$level();
        double bottom = Math.abs(position.y - level.getMinY());
        double top = Math.abs(position.y - (level.getMinY() + level.getHeight()));
        return Math.max(distance, (float) Math.max(bottom, top) + MARGIN_BLOCKS);
    }
}
