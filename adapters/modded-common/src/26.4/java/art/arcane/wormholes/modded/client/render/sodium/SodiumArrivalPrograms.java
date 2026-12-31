package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import org.joml.Vector3d;

final class SodiumArrivalPrograms {
    private SodiumArrivalPrograms() {
    }

    /**
     * Sizes the draw batches and the shared index buffer for the arriving camera and compiles one of the pipelines it will
     * draw with, work the swap frame would otherwise do. True once none is left to compile.
     */
    static boolean ready(SodiumWorldRenderer sodium, Viewport arriving, Vector3d origin, float distance) {
        RenderSectionManager sections = ((SodiumPortalRenderer) sodium).wormholes$sections();
        SodiumViewTerrain.collect((SodiumPortalSections) sections, arriving, distance);
        sodium.prepareChunkRendering(null, origin.x, origin.y, origin.z);
        return !(sections.getChunkRenderer() instanceof SodiumPortalDraws chunks)
            || SodiumTerrainPrograms.compileNext(chunks.wormholes$draws());
    }
}
