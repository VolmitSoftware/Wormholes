package art.arcane.wormholes.modded.client.render.sodium;

import net.caffeinemc.mods.sodium.client.render.chunk.ChunkUpdateTypes;

/**
 * Task ordering for terrain that is still arriving: while sections within range have never been built, every first build
 * is queued ahead of rebuilds and sorts of sections that already draw, since an unbuilt section shows a hole and a stale
 * one only old light or blocks. Implemented on Sodium's task-collecting tree and on the cull task that creates one.
 */
public interface SodiumFirstBuilds {
    /**
     * Larger than the whole range of Sodium's distance and frustum terms, so a first build at the far edge sorts ahead of a
     * rebuild beside the camera; Sodium's waiting-time term still lifts a rebuild past it after about a minute.
     */
    float REBUILD_DEFERRAL = 16.0F;

    static float priority(float sodiumPriority, int type) {
        return ChunkUpdateTypes.isInitialBuild(type) ? sodiumPriority : sodiumPriority + REBUILD_DEFERRAL;
    }

    void wormholes$firstBuildsFirst(boolean first);

    boolean wormholes$firstBuildsFirst();

    /** First builds this tree queued; zero once every section within range has been built. */
    int wormholes$firstBuilds();
}
