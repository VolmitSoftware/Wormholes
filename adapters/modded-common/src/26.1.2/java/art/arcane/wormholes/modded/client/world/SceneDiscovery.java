package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumSectionSearch;
import art.arcane.wormholes.modded.mixin.client.SceneOcclusionAccess;
import art.arcane.wormholes.modded.mixin.client.VanillaTerrainRendererAccess;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.SectionPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

/** Finds every visible section in the first frame after a crossing, where vanilla would take several frames. */
public final class SceneDiscovery {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);

    private static boolean requested;

    private SceneDiscovery() {
    }

    /** Asks for a full search before the main level is updated next. */
    public static void request() {
        requested = true;
    }

    static void cancel() {
        requested = false;
    }

    static void tick() {
    }

    public static void beforeUpdate(LevelRenderer renderer, Camera camera) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!requested || LevelScenes.showingOther() || renderer != minecraft.levelRenderer) {
            return;
        }
        if (SODIUM) {
            requested = false;
            SodiumSectionSearch.request(renderer);
            return;
        }
        VanillaTerrainRendererAccess access = (VanillaTerrainRendererAccess) renderer;
        ViewArea viewArea = access.wormholes$viewArea();
        SectionRenderDispatcher dispatcher = access.wormholes$terrainDispatcher();
        ClientLevel level = minecraft.level;
        if (viewArea == null || dispatcher == null || level == null) {
            return;
        }
        requested = false;
        viewArea.repositionCamera(SectionPos.of(camera.position()));
        dispatcher.setCameraPosition(camera.position());
        SectionOcclusionGraph graph = renderer.getSectionOcclusionGraph();
        graph.invalidate();
        graph.update(minecraft.smartCull, camera, camera.getCullFrustum(), renderer.getVisibleSections(),
            level.getChunkSource().getLoadedEmptySections());
        Future<?> discovery = ((SceneOcclusionAccess) graph).wormholes$fullUpdateTask();
        if (discovery != null) {
            await(discovery);
        }
    }

    private static void await(Future<?> discovery) {
        try {
            discovery.get();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            LOGGER.error("Interrupted while discovering the sections around a crossing", failure);
        } catch (ExecutionException failure) {
            LOGGER.error("Unable to discover the sections around a crossing", failure);
        }
    }
}
