package art.arcane.wormholes.modded.client.render.metal;

/** A vanilla render section numbered into its renderer's slot range. */
public interface MetalSlottedSection {
    /** The section's index inside its own view area, the one vanilla's occlusion graph sizes its arrays by. */
    int wormholes$localIndex();

    long wormholes$uploadedTime();
}
