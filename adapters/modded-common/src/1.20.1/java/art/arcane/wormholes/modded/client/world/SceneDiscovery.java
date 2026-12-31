package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumSectionSearch;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/** Finds every visible section in the first frame after a crossing, where vanilla would take several frames. */
public final class SceneDiscovery {
    private static final Logger LOGGER = LoggerFactory.getLogger("Wormholes");
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);

    private static boolean requested;

    private SceneDiscovery() {
    }

    /** Asks for a full search when the main level is drawn next. */
    public static void request() {
        if (SODIUM) {
            SodiumSectionSearch.request(Minecraft.getInstance().levelRenderer);
        } else {
            requested = true;
        }
    }

    static void cancel() {
        requested = false;
    }

    /** Runs vanilla's section search in place when one is requested for the main level, and in the background otherwise. */
    public static Future<?> discoverSections(LevelRenderer renderer, ExecutorService executor, Runnable discovery) {
        if (!requested || LevelScenes.showingOther() || renderer != Minecraft.getInstance().levelRenderer) {
            return executor.submit(discovery);
        }
        requested = false;
        try {
            discovery.run();
        } catch (RuntimeException failure) {
            LOGGER.error("Unable to discover the sections around a crossing", failure);
        }
        return CompletableFuture.completedFuture(null);
    }
}
