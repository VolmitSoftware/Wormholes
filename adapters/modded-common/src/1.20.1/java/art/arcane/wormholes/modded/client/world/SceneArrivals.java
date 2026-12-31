package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import art.arcane.wormholes.modded.client.render.sodium.SodiumSectionSearch;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** Terrain compiled ahead of an arrival, and the change to the scene that holds it. */
public final class SceneArrivals {
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);

    private SceneArrivals() {
    }

    /** Draws {@code destination} with the scene that was prepared for the arrival. A failure changes nothing. */
    public static void adopt(ClientLevel prepared, ClientLevel destination, Vec3 eye) {
        SceneHandover.run(prepared, destination, eye);
        SceneDiscovery.request();
    }

    /** Compiles the sections around an arrival, which only Sodium can do before the level is drawn. */
    public static void prepare(ClientLevel level, Vec3 eye, boolean fullColumns) {
        if (!SODIUM) {
            return;
        }
        LevelScenes.trackCurrent();
        if (level == LevelScenes.mainLevel() || LevelScenes.showingOther() && !LevelScenes.showing(level)) {
            return;
        }
        LevelScene scene = LevelScenes.scene(level);
        LevelScenes.show(level, () -> SodiumSectionSearch.prepareArrival(scene.renderer(), eye, fullColumns));
        scene.drawn();
    }
}
