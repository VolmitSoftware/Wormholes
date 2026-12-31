package art.arcane.wormholes.modded.client.render.sodium;

import art.arcane.wormholes.modded.client.render.PortalShaderScope;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.SimpleFrustum;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.client.world.LevelRendererExtension;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4fc;

/** Brings up Sodium terrain for a crossing: builds it ahead of the arrival and shows it in the arrival's first frame. */
public final class SodiumSectionSearch {
    private static boolean presenting;

    private SodiumSectionSearch() {
    }

    /** {@code renderer} became the main one. Its next terrain setup shows what it already holds. */
    public static void request(LevelRenderer renderer) {
        SodiumTerrainBackend.INSTANCE.markPortalUse();
        ((SodiumPortalRenderer) ((LevelRendererExtension) renderer).sodium$getWorldRenderer()).wormholes$discoveryArmed(true);
    }

    /** {@code facing} is the projection times the view rotation of the arriving camera. */
    public static void prepareArrival(LevelRenderer renderer, Vec3 camera, Matrix4fc facing) {
        prepareArrival(renderer, camera, new SimpleFrustum(new FrustumIntersection(facing)), false);
    }

    /** For an arrival whose view direction is not known. */
    public static void prepareArrival(LevelRenderer renderer, Vec3 camera) {
        prepareArrival(renderer, camera, HalfSpaceFrustum.OPEN, true);
    }

    private static void prepareArrival(LevelRenderer renderer, Vec3 camera, Frustum facing, boolean fullColumns) {
        SodiumTerrainBackend.INSTANCE.markPortalUse();
        boolean outer = presenting;
        presenting = true;
        try {
            SodiumArrivalBuild.prepare(renderer, camera, facing, fullColumns);
        } finally {
            presenting = outer;
        }
    }

    /** Whether uploads are for an arrival. Those skip Sodium's fade-in, or the player would arrive in fading terrain. */
    public static boolean presenting() {
        return presenting;
    }

    /**
     * Runs after Sodium's terrain setup. Its asynchronous culling has no result for a camera that just arrived, so without
     * this the first frame would show no terrain. Missing sections still go through Sodium's builder threads.
     */
    public static void showArrival(SodiumWorldRenderer renderer, Viewport viewport, FogParameters fog) {
        SodiumPortalRenderer world = (SodiumPortalRenderer) renderer;
        if (!world.wormholes$discoveryArmed() || SodiumLayers.slot() > 0 || PortalShaderScope.shadowPass()) {
            return;
        }
        RenderSectionManager sections = world.wormholes$sections();
        SodiumPortalSections internals = (SodiumPortalSections) sections;
        if (internals.wormholes$culling()) {
            internals.wormholes$settleCulling();
        }
        SodiumViewTerrain.collect(internals, viewport, internals.wormholes$searchDistance(fog));
        internals.wormholes$firstBuildsPending(true);
        sections.markGraphDirty();
        world.wormholes$discoveryArmed(false);
    }
}
