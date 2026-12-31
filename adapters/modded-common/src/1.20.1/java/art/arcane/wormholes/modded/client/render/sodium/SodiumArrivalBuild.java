package art.arcane.wormholes.modded.client.render.sodium;

import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.viewport.Viewport;
import me.jellysquid.mods.sodium.client.world.WorldRendererExtended;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/** Queues builds around an arrival on a renderer that no view draws yet, a frame's budget at a time. */
final class SodiumArrivalBuild {
    private static final float MARGIN_BLOCKS = 32.0F;

    private SodiumArrivalBuild() {
    }

    static void prepare(LevelRenderer renderer, Vec3 position, boolean fullColumns) {
        SodiumWorldRenderer sodium = ((WorldRendererExtended) renderer).sodium$getWorldRenderer();
        if (sodium != null) {
            SodiumDevice.managed(() -> build(sodium, position, fullColumns));
        }
    }

    private static void build(SodiumWorldRenderer sodium, Vec3 position, boolean fullColumns) {
        SodiumViewTerrain.reloadIfResized(sodium);
        SodiumPortalRenderer world = (SodiumPortalRenderer) sodium;
        RenderSectionManager sections = world.wormholes$sections();
        if (sections == null) {
            return;
        }
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        world.wormholes$processChunkEvents();
        sections.uploadChunks();
        long section = SectionPos.asLong(SectionPos.posToSectionCoord(position.x), SectionPos.posToSectionCoord(position.y),
            SectionPos.posToSectionCoord(position.z));
        SodiumArrivalPreparation preparation = internals.wormholes$arrivalPreparation();
        if (!preparation.needed(section, internals.wormholes$terrainRevision()) || !world.wormholes$claimBuild(SodiumLayers.epoch())) {
            return;
        }
        Viewport open = new Viewport(SodiumOpenFrustum.INSTANCE, new Vector3d(position.x, position.y, position.z));
        SodiumVisibleSections.Arrival arrival = SodiumVisibleSections.arrival(internals, open, distance(internals, position, fullColumns));
        internals.wormholes$rebuildLists(arrival.rebuilds());
        sections.updateChunks(false);
        preparation.prepared(section, internals.wormholes$terrainRevision(), arrival.complete());
    }

    private static float distance(SodiumPortalSections sections, Vec3 position, boolean fullColumns) {
        float distance = sections.wormholes$buildDistance() + MARGIN_BLOCKS;
        if (!fullColumns) {
            return distance;
        }
        ClientLevel level = sections.wormholes$level();
        double bottom = Math.abs(position.y - level.getMinBuildHeight());
        double top = Math.abs(position.y - level.getMaxBuildHeight());
        return Math.max(distance, (float) Math.max(bottom, top) + MARGIN_BLOCKS);
    }
}
