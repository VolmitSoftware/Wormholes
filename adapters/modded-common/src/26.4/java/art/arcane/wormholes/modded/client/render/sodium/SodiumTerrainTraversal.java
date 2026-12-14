package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.CoordinateSectionVisitor;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.RemovableMultiForest;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;

/** Keep Sodium's version-specific traversal signature and fog policy here. */
final class SodiumTerrainTraversal {
    private SodiumTerrainTraversal() {
    }

    static void arrival(RemovableMultiForest forest, CoordinateSectionVisitor visitor, Viewport viewport, float distance) {
        forest.prepareForTraversal();
        forest.traverse(visitor, viewport, distance, false);
    }

    static void visible(RemovableMultiForest forest, CoordinateSectionVisitor visitor, Viewport viewport, float distance) {
        forest.prepareForTraversal();
        forest.traverse(visitor, viewport, distance, SodiumClientMod.options().performance.useSphericalRenderFog);
    }
}
