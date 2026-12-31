package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.world.LevelScene;
import net.minecraft.client.renderer.LevelRenderer;

/** What draws one level. In this version the renderer also extracts its own state. */
public record LevelEngine(LevelRenderer renderer) {
    static LevelEngine home(LevelRenderer renderer) {
        return new LevelEngine(renderer);
    }

    static LevelEngine of(LevelScene scene) {
        return new LevelEngine(scene.renderer());
    }
}
