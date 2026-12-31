package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.render.sodium.SodiumSectionSearch;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;

import java.util.function.Consumer;

/** Terrain compiled ahead of an arrival, and the change to the scene that holds it. */
public final class SceneArrivals {
    private SceneArrivals() {
    }

    /** Draws {@code destination} with the scene that was prepared for the arrival. A failure changes nothing. */
    public static void adopt(ClientLevel prepared, ClientLevel destination, Vec3 eye) {
        SceneHandover.run(prepared, destination, eye);
        SceneDiscovery.request();
    }

    /** Compiles the terrain the camera will face after a crossing. */
    public static void prepare(ClientLevel level, Vec3 eye, Matrix4fc facing) {
        prepare(level, eye, (LevelRenderer renderer) -> SodiumSectionSearch.prepareArrival(renderer, eye, facing));
    }

    /** Compiles every section around an arrival whose view direction is not known. */
    public static void prepare(ClientLevel level, Vec3 eye) {
        prepare(level, eye, (LevelRenderer renderer) -> SodiumSectionSearch.prepareArrival(renderer, eye));
    }

    private static void prepare(ClientLevel level, Vec3 eye, Consumer<LevelRenderer> sodium) {
        if (!ArrivalTerrain.supported()) {
            return;
        }
        LevelScenes.trackCurrent();
        if (level == LevelScenes.mainLevel() || LevelScenes.showingOther() && !LevelScenes.showing(level)) {
            return;
        }
        LevelScene scene = LevelScenes.scene(level);
        scene.arrival().prepare(scene, eye, sodium);
        scene.drawn();
    }
}
