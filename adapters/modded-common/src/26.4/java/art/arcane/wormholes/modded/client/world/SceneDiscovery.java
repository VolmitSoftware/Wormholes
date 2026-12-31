package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.ClientRenderAccess;
import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumSectionSearch;
import art.arcane.wormholes.modded.client.render.stencil.PortalBackends;
import art.arcane.wormholes.modded.client.render.stencil.VanillaViewTerrain;
import art.arcane.wormholes.modded.mixin.client.ArrivalExtractorAccess;
import art.arcane.wormholes.modded.mixin.client.SceneLevelRendererAccess;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ChunkLoadingRenderState;
import net.minecraft.core.SectionPos;

import java.util.OptionalDouble;

/** Finds every visible section in the first frame after a crossing, where vanilla would take several frames. */
public final class SceneDiscovery {
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);

    private static boolean requested;
    private static int recoveryTicks;

    private SceneDiscovery() {
    }

    /** Asks for a full search before the main level is extracted next. */
    public static void request() {
        requested = true;
    }

    static void cancel() {
        requested = false;
        recoveryTicks = 0;
    }

    /** Goes on compiling around the player until the normal search finds the terrain of a streamed arrival. */
    static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (recoveryTicks > 0 && minecraft.level != null && minecraft.player != null) {
            recover(minecraft, recoveryTicks);
        }
    }

    public static void beforeExtract(LevelExtractor extractor) {
        Minecraft minecraft = Minecraft.getInstance();
        if (extractor != minecraft.levelExtractor) {
            return;
        }
        chunkLayerSampler(minecraft);
        if (!requested || LevelScenes.showingOther()) {
            return;
        }
        if (SODIUM) {
            requested = false;
            SodiumSectionSearch.request(minecraft.levelRenderer);
            return;
        }
        LevelRenderer renderer = minecraft.levelRenderer;
        ArrivalExtractorAccess pending = (ArrivalExtractorAccess) extractor;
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
        if (minecraft.player != null && !PortalBackends.decision().stencilViews()) {
            recover(minecraft, StreamedArrivalTerrain.RECOVERY_TICKS);
        }
        ClientChunkCache chunks = minecraft.level.getChunkSource();
        ChunkLoadingRenderState loading = new ChunkLoadingRenderState();
        loading.addedLoadedChunks = chunks.addedLoadedChunks();
        loading.removedLoadedChunks = chunks.removedLoadedChunks();
        loading.addedEmptySections = chunks.addedEmptySections();
        loading.removedEmptySections = chunks.removedEmptySections();
        VanillaViewTerrain.INSTANCE.arrive(renderer, camera, minecraft.options.fov().get(), loading);
    }

    private static void recover(Minecraft minecraft, int remaining) {
        recoveryTicks = StreamedArrivalTerrain.recover(minecraft, remaining) ? remaining - 1 : 0;
    }

    /**
     * Vanilla makes this sampler inside its main pass, but the shadow pass of a shader pack draws compiled sections before it.
     * The reset lets the main pass still make its own, so filters of other mods keep working.
     */
    private static void chunkLayerSampler(Minecraft minecraft) {
        SceneLevelRendererAccess access = (SceneLevelRendererAccess) minecraft.levelRenderer;
        if (access.wormholes$chunkLayerSampler() != null) {
            return;
        }
        OptionsRenderState options = minecraft.gameRenderer.gameRenderState().optionsRenderState;
        int anisotropy = options.textureFiltering == TextureFilteringMethod.ANISOTROPIC ? options.maxAnisotropyValue : 1;
        access.wormholes$chunkLayerSampler(RenderSystem.getDevice().createSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
            FilterMode.LINEAR, FilterMode.LINEAR, anisotropy, OptionalDouble.empty()));
        minecraft.levelExtractor.resetSampler();
    }
}
