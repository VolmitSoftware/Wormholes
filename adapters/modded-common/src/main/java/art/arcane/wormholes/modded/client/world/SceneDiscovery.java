package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumSectionSearch;
import art.arcane.wormholes.modded.client.render.stencil.VanillaViewTerrain;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ChunkLoadingRenderState;
import net.minecraft.core.SectionPos;

/** Finds every visible section in the first frame after a crossing, where vanilla would take several frames. */
public final class SceneDiscovery {
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);

    private static boolean requested;

    private SceneDiscovery() {
    }

    /** Asks for a full search before the main level is extracted next. */
    public static void request() {
        requested = true;
    }

    static void cancel() {
        requested = false;
    }

    static void tick() {
    }

    public static void beforeExtract(LevelExtractor extractor) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!requested || LevelScenes.showingOther() || extractor != minecraft.levelExtractor) {
            return;
        }
        if (SODIUM) {
            requested = false;
            SodiumSectionSearch.request(minecraft.levelRenderer);
            return;
        }
        LevelRenderer renderer = minecraft.levelRenderer;
        ArrivalExtractorAccess pending = (ArrivalExtractorAccess) extractor;
        if (ArrivalTerrain.METAL && minecraft.player != null
            && (pending.wormholes$arrivalGeometryPending() || pending.wormholes$arrivalLevelPending())) {
            // A resource reload can discard the prepared area during the swap. Rebuild at the incoming eye.
            LevelScenes.scene(minecraft.level).settle();
            MetalArrivalTerrain.recover(minecraft.level, renderer, pending.wormholes$arrivalUpdates(), minecraft.player.getEyePosition());
        }
        ViewArea viewArea = renderer.viewArea();
        SectionRenderDispatcher dispatcher = renderer.sectionRenderDispatcher();
        CameraRenderState camera = ClientRenderAccess.gameState(minecraft).levelRenderState.cameraRenderState;
        // Keep the request until the extractor has installed the incoming view area.
        if (viewArea == null || dispatcher == null || !camera.initialized || pending.wormholes$arrivalGeometryPending()
            || pending.wormholes$arrivalLevelPending() || viewArea.getViewDistance() != minecraft.options.getEffectiveRenderDistance()) {
            return;
        }
        requested = false;
        viewArea.repositionCamera(SectionPos.of(camera.pos));
        dispatcher.setCameraPosition(camera.pos);
        ClientChunkCache chunks = minecraft.level.getChunkSource();
        ChunkLoadingRenderState loading = new ChunkLoadingRenderState();
        loading.addedLoadedChunks = chunks.addedLoadedChunks();
        loading.removedLoadedChunks = chunks.removedLoadedChunks();
        loading.addedEmptySections = chunks.addedEmptySections();
        loading.removedEmptySections = chunks.removedEmptySections();
        VanillaViewTerrain.INSTANCE.arrive(renderer, camera, minecraft.options.fov().get(), loading);
    }
}
