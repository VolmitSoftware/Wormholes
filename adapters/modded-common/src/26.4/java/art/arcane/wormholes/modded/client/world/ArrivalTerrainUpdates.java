package art.arcane.wormholes.modded.client.world;

/** Changes to the vanilla extractor's terrain since the last arrival scan. */
public interface ArrivalTerrainUpdates {
    long wormholes$terrainRevision();

    /** False also covers trackers without column history. */
    default boolean wormholes$columnUnchanged(int x, int z, long since) {
        return false;
    }
}
