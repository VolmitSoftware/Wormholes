package art.arcane.wormholes.modded.client.render.stencil;

import art.arcane.wormholes.modded.client.world.LevelScene;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.extract.LevelExtractor;

/** What draws one level: its renderer and the extractor that fills the state of that renderer. */
public record LevelEngine(LevelRenderer renderer, LevelExtractor extractor) {
    static LevelEngine home(LevelRenderer renderer) {
        return new LevelEngine(renderer, Minecraft.getInstance().levelExtractor);
    }

    static LevelEngine of(LevelScene scene) {
        return new LevelEngine(scene.renderer(), scene.extractor());
    }
}
