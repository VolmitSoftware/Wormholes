package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.PortalLayer;
import art.arcane.wormholes.modded.client.render.stencil.TerrainBackend;

public final class SodiumTerrainBackend implements TerrainBackend {
    public static final SodiumTerrainBackend INSTANCE = new SodiumTerrainBackend();

    private SodiumTerrainBackend() {
    }

    static boolean shaderTerrain() {
        return PortalBackends.pipeline().deferred();
    }

    @Override
    public String name() {
        return "sodium";
    }

    @Override
    public boolean clipsTerrain() {
        return SodiumClipShaders.ready() || shaderTerrain();
    }

    // Iris already sets up terrain and shadow lists for a dedicated destination renderer.
    // A shared renderer must preserve the enclosing view. Plain Sodium needs the layer's clip uniform.
    static boolean needsLayer(boolean shared, boolean shaders) {
        return shared || !shaders;
    }

    @Override
    public void beginLayer(PortalLayer layer) {
        if (needsLayer(layer.shared(), shaderTerrain())) {
            SodiumLayers.begin(layer);
        }
    }

    @Override
    public void endLayer(PortalLayer layer) {
        if (SodiumLayers.slot() == layer.depth()) {
            SodiumLayers.end(layer);
        }
    }
}
