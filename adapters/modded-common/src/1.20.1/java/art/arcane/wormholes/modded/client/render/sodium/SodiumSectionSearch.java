package art.arcane.wormholes.modded.client.render.sodium;

import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.chunk.RenderSectionManager;
import me.jellysquid.mods.sodium.client.render.viewport.Viewport;
import me.jellysquid.mods.sodium.client.world.WorldRendererExtended;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;

/** Brings up Sodium terrain for a crossing: builds it ahead of the arrival and completes it in the arrival's first frame. */
public final class SodiumSectionSearch {
    private static final int MAX_ROUNDS = 32;

    private SodiumSectionSearch() {
    }

    /** {@code renderer} became the main one. Its next terrain setup waits for the terrain in view. */
    public static void request(LevelRenderer renderer) {
        SodiumPortalRenderer world = (SodiumPortalRenderer) ((WorldRendererExtended) renderer).sodium$getWorldRenderer();
        if (world != null) {
            world.wormholes$discoveryArmed(true);
        }
    }

    /** {@code fullColumns} is for an arrival whose view direction is not known. */
    public static void prepareArrival(LevelRenderer renderer, Vec3 camera, boolean fullColumns) {
        SodiumArrivalBuild.prepare(renderer, camera, fullColumns);
    }

    /** Runs after Sodium's terrain setup, inside its managed code. A built section can open the way to more, hence the rounds. */
    public static void showArrival(SodiumWorldRenderer renderer, Camera camera, Viewport viewport, boolean spectator) {
        SodiumPortalRenderer world = (SodiumPortalRenderer) renderer;
        if (!world.wormholes$discoveryArmed() || SodiumLayers.slot() > 0) {
            return;
        }
        RenderSectionManager sections = world.wormholes$sections();
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        int buildFrame = internals.wormholes$updatedFrame();
        for (int round = 0; round < MAX_ROUNDS; round++) {
            int frame = SodiumLayers.nextFrame();
            sections.update(camera, viewport, frame, spectator);
            if (!SodiumVisibleSections.pending(internals.wormholes$rebuildLists())) {
                break;
            }
            // Sodium drops meshes stamped with an older frame than the section's last build, and search frames are the oldest.
            internals.wormholes$updatedFrame(buildFrame);
            sections.updateChunks(true);
            sections.uploadChunks();
            internals.wormholes$updatedFrame(frame);
        }
        sections.markGraphDirty();
        world.wormholes$discoveryArmed(false);
    }
}
