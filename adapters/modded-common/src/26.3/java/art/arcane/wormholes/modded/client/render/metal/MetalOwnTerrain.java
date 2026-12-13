package art.arcane.wormholes.modded.client.render.metal;

/** Metal Shaders' terrain store ({@code mcopt.metal.own.OwnTerrain}): the two events it keys by section slot. */
public interface MetalOwnTerrain {
    /** The section in {@code slot} now holds {@code mesh}; a mesh the store built before keeps its built records. */
    void wormholes$publish(int slot, Object mesh, int x, int y, int z, long uploadedMs);

    /** The section in {@code slot} holds nothing; the store keeps the mesh it had there. */
    void wormholes$clear(int slot);
}
