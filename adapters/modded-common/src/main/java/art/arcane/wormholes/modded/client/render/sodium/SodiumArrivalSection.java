package art.arcane.wormholes.modded.client.render.sodium;

public interface SodiumArrivalSection {
    boolean wormholes$terrainComplete();

    /**
     * Whether the section draws what it holds or a previous mesh of it: built, and either up to date or still holding
     * geometry while its rebuild is pending. A built section without geometry that is dirty may have gained blocks.
     */
    boolean wormholes$drawable();

    boolean wormholes$buildsPending();
}
