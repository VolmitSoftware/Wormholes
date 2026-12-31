package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.mixin.client.PortalLevelRendererAccess;
import art.arcane.wormholes.modded.mixin.client.VanillaTerrainRendererAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ChunkLoadingRenderState;
import net.minecraft.core.SectionPos;

import java.util.ArrayDeque;
import java.util.Deque;

/** Terrain of the views drawn by the game itself. */
public final class VanillaViewTerrain implements TerrainBackend {
    public static final VanillaViewTerrain INSTANCE = new VanillaViewTerrain();

    private final Deque<OpenLayer> layers = new ArrayDeque<>();
    private final ArrivalView arrival = new ArrivalView();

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
        layers.push(new OpenLayer(layer));
    }

    @Override
    public void endLayer(PortalLayer layer) {
        if (layers.isEmpty() || layers.peek().layer != layer) {
            throw new IllegalStateException("Only the innermost layer can end");
        }
        layers.pop();
    }

    /** Whether {@code renderer} works for a view now, which finds its sections without the graph of the renderer. */
    public boolean inLayer(LevelRenderer renderer) {
        OpenLayer open = layers.peek();
        return open != null && open.layer.renderer() == renderer;
    }

    /** Fills the section lists the extractor is about to read. */
    public void discoverSections(LevelRenderer renderer, Camera camera) {
        if (layers.isEmpty()) {
            if (!arrival.draw(renderer, camera)) {
                arrival.clear();
            }
            return;
        }
        OpenLayer open = layers.peek();
        PortalLayer layer = open.layer;
        ViewArea area = renderer.viewArea();
        if (layer.renderer() != renderer || area == null) {
            return;
        }
        layer.visibleSections().clear();
        layer.nearbySections().clear();
        if (!layer.shared()) {
            area.repositionCamera(SectionPos.of(camera.position()));
        }
        SectionSweep.collect(area, camera.getCullFrustum(), layer.worldClipPlane(), camera.position(), layer.visibleSections(), layer.nearbySections());
        open.discovered = true;
    }

    /** Builds and uploads the sections of a layer before it draws them instead of after. */
    public void prepareDraw(LevelRenderer renderer, CameraRenderState camera) {
        OpenLayer open = layers.peek();
        if (open == null || !open.discovered || open.prepared || open.layer.shared() || open.layer.renderer() != renderer
            || open.layer.camera() != camera) {
            return;
        }
        VanillaTerrainRendererAccess access = (VanillaTerrainRendererAccess) renderer;
        access.wormholes$compileTerrain(camera);
        ((PortalLevelRendererAccess) renderer).wormholes$portalState().sectionUpdateRenderStates.clear();
        SectionRenderDispatcher dispatcher = access.wormholes$terrainDispatcher();
        dispatcher.lock();
        try {
            dispatcher.uploadTerrainBuffersToGpu();
        } finally {
            dispatcher.unlock();
        }
        open.prepared = true;
    }

    /** Whether {@link #prepareDraw} did the game's own builds and upload for the layer that is drawing. */
    public boolean preparedDraw(LevelRenderer renderer) {
        OpenLayer open = layers.peek();
        return open != null && open.prepared && open.layer.renderer() == renderer;
    }

    public void arrive(LevelRenderer renderer, CameraRenderState camera, int fov, ChunkLoadingRenderState loading) {
        arrival.arrive(renderer, camera, fov, loading);
    }

    public void clearArrival() {
        arrival.clear();
    }

    private static final class OpenLayer {
        private final PortalLayer layer;
        private boolean discovered;
        private boolean prepared;

        private OpenLayer(PortalLayer layer) {
            this.layer = layer;
        }
    }
}
