package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.mixin.client.VanillaTerrainRendererAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.core.SectionPos;

import java.util.ArrayDeque;
import java.util.Deque;

/** Terrain of the views drawn by the game itself. */
public final class VanillaViewTerrain implements TerrainBackend {
    public static final VanillaViewTerrain INSTANCE = new VanillaViewTerrain();

    private final Deque<PortalLayer> layers = new ArrayDeque<>();

    private VanillaViewTerrain() {
    }

    @Override
    public String name() {
        return "vanilla";
    }

    @Override
    public boolean clipsTerrain() {
        return true;
    }

    @Override
    public void beginLayer(PortalLayer layer) {
        layers.push(layer);
    }

    @Override
    public void endLayer(PortalLayer layer) {
        if (layers.peek() != layer) {
            throw new IllegalStateException("Only the innermost layer can end");
        }
        layers.pop();
    }

    /** Finds and builds the sections of the open layer. The game uploads and draws them right after. */
    public void discoverSections(LevelRenderer renderer, Camera camera) {
        PortalLayer layer = layers.peek();
        VanillaTerrainRendererAccess access = (VanillaTerrainRendererAccess) renderer;
        ViewArea area = access.wormholes$viewArea();
        if (layer == null || layer.renderer() != renderer || area == null) {
            return;
        }
        layer.visibleSections().clear();
        layer.nearbySections().clear();
        if (!layer.shared()) {
            SectionPos section = SectionPos.of(camera.position());
            // Moving the area walks through all of its sections.
            if (!section.equals(area.getCameraSectionPos())) {
                area.repositionCamera(section);
            }
            access.wormholes$terrainDispatcher().setCameraPosition(camera.position());
        }
        SectionSweep.collect(area, camera.getCullFrustum(), layer.worldClipPlane(), camera.position(), layer.visibleSections(), layer.nearbySections());
        if (!layer.shared()) {
            access.wormholes$compileTerrain(camera);
        }
    }
}
