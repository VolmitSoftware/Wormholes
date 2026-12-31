package art.arcane.wormholes.modded.client.world;

import art.arcane.wormholes.modded.client.render.WormholesRenderers;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** The terrain one scene compiles ahead of an arrival, which only Sodium can do in this Minecraft version. */
final class ArrivalTerrain {
    private static final boolean SODIUM = WormholesRenderers.installed(WormholesRenderers.SODIUM);

    static boolean supported() {
        return SODIUM;
    }

    void prepare(SceneEngine engine, Vec3 eye, Consumer<LevelRenderer> sodium) {
        LevelScenes.show(engine.level(), () -> sodium.accept(engine.renderer()));
    }

    void tick() {
    }

    void clear() {
    }
}
